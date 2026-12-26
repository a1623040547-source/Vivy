package app.vivy.android;

import java.io.*;
import java.net.*;
import java.util.Locale;
import javax.net.ssl.SSLException;
import org.json.*;

// Only the codes below and numeric metadata may travel to the journal or UI.
// Never retain a provider error body, exception text, prompt, or partial action.
final class ModelFailure extends IOException {
  final String code;
  final int http;
  final long retryAfter;

  ModelFailure(String code) {
    this(code, 0, 0);
  }

  private ModelFailure(String code, int http, long retryAfter) {
    super(http == 0 ? code : "Service returned HTTP " + http);
    this.code = code;
    this.http = http;
    this.retryAfter = retryAfter;
  }

  static ModelFailure service(int http, String body, String retryHeader) {
    String code =
        switch (http) {
          case 401, 403 -> "auth";
          case 408 -> "timeout";
          case 413 -> "context_limit";
          case 429 -> "rate_limit";
          case 500, 502, 503, 504 -> "unavailable";
          default -> "service";
        };
    if (http == 200 || http == 400 || http == 422) {
      String message = body.toLowerCase(Locale.ROOT);
      if ((http==400 || http==422) && message.contains("tool") &&
          (message.contains("not support") || message.contains("unsupported") || message.contains("unknown parameter"))) code="tool_format";
      if (message.contains("context_length")
          || message.contains("context length")
          || message.contains("context window")
          || message.contains("context_limit")
          || message.contains("prompt is too long")
          || message.contains("input_too_long")
          || message.contains("input token count exceeds")) code = "context_limit";
    }
    long wait = 0;
    if (retryHeader != null) {
      String value = retryHeader.trim();
      try {
        wait = value.matches("[0-9]+")
            ? Math.multiplyExact(Long.parseLong(value), 1000L)
            : Math.max(0L, java.time.ZonedDateTime.parse(value,
                java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                - System.currentTimeMillis());
      } catch (java.time.format.DateTimeParseException malformed) {
        // An unusable hint leaves ordinary backoff in effect.
      } catch (NumberFormatException | ArithmeticException overflow) {
        wait = Long.MAX_VALUE;
      }
    }
    return new ModelFailure(code, http, wait);
  }

  static ModelFailure classify(Exception problem) {
    if (problem instanceof ModelFailure) return (ModelFailure) problem;
    if (problem instanceof SSLException) return new ModelFailure("tls");
    if (problem instanceof SocketTimeoutException) return new ModelFailure("timeout");
    if (problem instanceof SocketException
        || problem instanceof UnknownHostException
        || problem instanceof EOFException) return new ModelFailure("network");
    if (problem instanceof java.nio.charset.CharacterCodingException
        || problem instanceof JSONException) return new ModelFailure("protocol");
    if (problem instanceof IOException) return new ModelFailure("io");
    return new ModelFailure("configuration");
  }

  boolean needsRepair() {
    return code.matches("invalid_decision|truncated|empty|reasoning_only|unsupported_tool|tool_format");
  }

  boolean temporary() {
    return retryAfter <= 300_000
        && code.matches("core_start|core_receipt|core_request|core_response|core_event|core_timeout|core_closed|timeout|network|rate_limit|unavailable|incomplete_stream|protocol|io");
  }

  // Regenerate a complete, smaller action. No part of the rejected action is
  // echoed, executed or spliced into the next model response.
  Object corrected(Object prompt, boolean tools) throws JSONException {
    if (tools && prompt instanceof JSONArray) {
      JSONArray turns = new JSONArray(prompt.toString());
      JSONObject system = turns.getJSONObject(0);
      if ("system".equals(system.optString("role"))) {
        system.put("content", system.getString("content") +
            "\nPrevious response rejected (" + code + "). No action ran. " +
            "Send a single registered function call and wait for its result, or plain final text." +
            (code.equals("invalid_decision") ? " A function call requires its registered name and arguments. Use name for the function identifier. The op field belongs only inside arguments for vivy_action." : ""));
        return turns;
      }
    }
    String suffix =
        "\nNo action ran for this decision. Do not return only reasoning. "
            + (code.equals("truncated") ? "Output reached its limit. Split the work. " : "")
            + "Return exactly one complete, concise JSON object with op. No commentary, "
            + "native tool calls, or code fences. For long edits use a smaller patch.";
    if (prompt instanceof String) return prompt + suffix;
    JSONArray turns = new JSONArray(prompt.toString());
    JSONObject last = turns.getJSONObject(turns.length() - 1);
    last.put("content", last.getString("content") + suffix);
    return turns;
  }

  String describe(boolean zh) {
    String text =
        switch (code) {
          case "auth" -> zh ? "模型服务拒绝了当前凭据或访问权限。" : "Model access was denied.";
          case "context_limit" ->
              zh ? "输入超过模型服务的限制。" : "The input exceeded the model service limit.";
          case "timeout" -> zh ? "等待模型响应超时。" : "The model request timed out.";
          case "network", "io" ->
              zh ? "与模型服务的连接中断。" : "The connection to the model service failed.";
          case "tls" -> zh ? "模型服务的安全连接失败。" : "The secure connection to the model service failed.";
          case "changed" ->
              zh
                  ? "模型连接已变更，已丢弃旧结果。"
                  : "The model connection changed. Its old response was discarded.";
          case "core_timeout" -> zh ? "等待 Codex 核心超时，任务已保存。" : "Codex timed out. Task saved.";
          case "core_closed" -> zh ? "Codex 连接提前关闭，任务已保存。" : "Codex connection closed early. Task saved.";
          case "core_start" -> zh ? "无法启动本地 Codex 会话。" : "Cannot start the local Codex session.";
          case "core_receipt" -> zh ? "无法提交工具回执。" : "Cannot submit the tool receipt.";
          case "core_request" -> zh ? "本地请求与当前工具调用不匹配。" : "Local request did not match the outstanding call.";
          case "core_response" -> zh ? "无法向本地 Codex 返回模型响应。" : "Cannot deliver the response to Codex.";
          case "core_event" -> zh ? "本地 Codex 返回了意外事件，未执行本次操作。" : "Unexpected Codex event. This action was not dispatched.";
          case "reasoning_only" -> zh ? "模型仅返回推理，没有可执行调用或最终答复，已保留进度。" : "Only reasoning was returned. No action or final answer. Progress saved.";
          case "tool_format" -> zh ? "当前模型接口不接受工具格式。" : "The endpoint rejected the tool format.";
          case "configuration" -> zh ? "无法加载模型连接配置。" : "The model connection could not be loaded.";
          case "rate_limit" -> zh ? "模型服务已限流。" : "The model service is rate limiting requests.";
          case "response_limit" -> zh ? "模型响应过大，已停止读取。" : "The response exceeded the size limit.";
          case "truncated" -> zh ? "模型输出被截断。" : "The model stopped at its output limit.";
          case "incomplete_stream" -> zh ? "模型响应流提前中断。" : "The model stream ended prematurely.";
          case "refusal" -> zh ? "模型服务拒绝了本次请求。" : "The model declined this request.";
          case "empty" -> zh ? "模型没有返回工具调用或最终答复，已保留进度。" : "No tool call or final message arrived. Progress saved.";
          case "protocol" -> zh ? "无法识别模型接口返回的数据。" : "The model response format was invalid.";
          case "unsupported_tool", "invalid_decision" ->
              zh ? "未获得完整可用的操作指令。" : "The model did not return a valid action.";
          default -> zh ? "模型服务未能完成请求。" : "The model service could not complete the request.";
        };
    return text + (http >= 400 ? " HTTP " + http : "");
  }
}
