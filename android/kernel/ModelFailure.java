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
  int orphanSearch=-1;
  String providerCode="";
  JSONObject requestDiagnostic;
  final long retryAfter;
  // This is advisory only. Delivery uncertainty still controls replay.
  private final long planRetryAt;
  private final boolean planLimit;

  enum RejectedCall { EMPTY, ID, NAME, INDEX, CHANGED_ID, DUPLICATE_ID, FORMAT, SCOPE, RECEIPT }
  static ModelFailure rejected(RejectedCall reason) throws JSONException {
    ModelFailure f=new ModelFailure("unsupported_tool");
    f.requestDiagnostic=new JSONObject().put("callRejected",reason.name());
    return f;
  }

  ModelFailure(String code) {
    this(code, 0, 0);
  }

  private ModelFailure(String code, int http, long retryAfter) {
    this(code, http, retryAfter, "plan_limit".equals(code));
  }

  private ModelFailure(String code, int http, long retryAfter, boolean planLimit) {
    super(http == 0 ? code : "Service returned HTTP " + http);
    this.code = code;
    this.http = http;
    this.retryAfter = retryAfter;
    this.planLimit = planLimit;
    long now = System.currentTimeMillis();
    planRetryAt = planLimit && retryAfter > 0 && retryAfter <= 253402300799999L - now
        ? now + retryAfter : 0;
  }

  // Keep only the official discriminant. Error messages may contain request data.
  static String terminal(JSONObject turn) {
    String status=turn.optString("status");
    if ("interrupted".equals(status)) return "turn_interrupted";
    if ("completed".equals(status)) return "turn_empty";
    if (!"failed".equals(status)) return "turn_invalid";
    JSONObject error=turn.optJSONObject("error");
    Object info=error==null?null:error.opt("codexErrorInfo");
    if (info instanceof JSONObject tagged && tagged.length()==1) info=tagged.keys().next();
    return switch(String.valueOf(info)) {
      case "httpConnectionFailed" -> "rpc_connect";
      case "responseStreamConnectionFailed" -> "rpc_stream_connect";
      case "responseStreamDisconnected" -> "rpc_stream_lost";
      case "responseTooManyFailedAttempts" -> "rpc_stream_exhausted";
      case "contextWindowExceeded" -> "context_limit";
      case "unauthorized" -> "auth";
      case "rateLimitExceeded" -> "rate_limit";
      case "badRequest", "invalidPrompt" -> "rpc_rejected";
      case "null", "other" -> "turn_failed";
      default -> "rpc_unknown";
    };
  }

  // In addition to this classification, the engine must have proved
  // non-delivery. A generic failed turn by itself never authorizes replay.
  boolean reconnectable(){
    return "core_closed".equals(code) || "turn_failed".equals(code) || transportLoss(code);
  }

  static boolean transportLoss(String code) {
    return code.equals("rpc_connect") || code.startsWith("rpc_stream_");
  }

  static ModelFailure planService(int http,String body,String retryHeader) {
    String code="";
    try {code=new org.json.JSONObject(body).getJSONObject("error").getString("code");}
    catch(Exception ignored) {}
    return switch(code) {
      case "subscription_sharing_usage_limit_exceeded" -> new ModelFailure("plan_limit",http,retryDelay(retryHeader));
      case "subscription_sharing_user_not_eligible" -> new ModelFailure("plan_unavailable",http,0);
      case "subscription_sharing_usage_unavailable" -> new ModelFailure("unavailable",http,0);
      default -> service(http,body,retryHeader);
    };
  }

  private static long retryDelay(String retryHeader) {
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
    return wait;
  }

  ModelFailure planStreamFailure(String retryHeader) {
    return planLimit && retryHeader != null
        ? new ModelFailure(code,http,retryDelay(retryHeader)) : this;
  }

  static ModelFailure service(int http, String body, String retryHeader) {
    String code =
        switch (http) {
          case 401, 403 -> "auth";
          case 408 -> "timeout";
          case 413 -> "context_limit";
          case 429 -> "rate_limit";
          case 500, 502, 503, 504, 520, 521, 522, 523, 524, 529 -> "unavailable";
          default -> "service";
        };
    if (http == 200 || http == 400 || http == 422) {
      String message = body.toLowerCase(Locale.ROOT);
      if (message.contains("context_length")
          || message.contains("context length")
          || message.contains("context window")
          || message.contains("context_limit")
          || message.contains("prompt is too long")
          || message.contains("input_too_long")
          || message.contains("input token count exceeds")) code = "context_limit";
    }
    long wait = retryDelay(retryHeader);
    String safe="";
    try {
      JSONObject error=new JSONObject(body);
      if(error.has("error"))error=error.getJSONObject("error");
      String value=error.optString("code");
      if(value.isEmpty()||error.isNull("code"))value=error.optString("type");
      if(value.matches("invalid_request_error|invalid_request|invalid_parameter|invalid_api_key|context_length_exceeded|rate_limit_exceeded|insufficient_quota|server_error|authentication_error|bad_request"))safe=value;
      String message=error.optString("message").toLowerCase(Locale.ROOT);
      if ((http==400 || http==404 || http==422) &&
          (value.matches("model_not_found|unsupported_model|model_not_supported") ||
           (value.equals("invalid_request_error") && message.startsWith("the '") &&
            message.endsWith("' model is not supported when using codex with a chatgpt account.")))) {
        code="model_unavailable";
      } else if(http==400 || http==422) {
        String param=error.optString("param");
        // Only a rejection of the entire parameter establishes a capability mismatch.
        // A single invalid schema or choice says nothing about other tools.
        if (code.equals("service") &&
            (value.matches("image_input_unsupported|unsupported_image_input|vision_not_supported") ||
             message.matches("(?s).*(?:model|endpoint) (?:does not|doesn't|cannot) (?:support|accept|process) (?:images|image inputs?|vision|image_url)(?:[.,;!]|$).*") ||
             message.matches("(?s).*(?:image inputs?|vision|images) (?:is|are) not supported (?:by|for|on|with) (?:this|the|that|your) (?:model|endpoint).*") ||
             message.replace("'","").contains("image_url is only supported by certain models") ||
             message.contains("model only supports text input"))) {
          code="image_input_unsupported";
        } else if(param.equals("tools") && "unsupported_parameter".equals(error.opt("code"))) {
          code="tools_unsupported";
          safe="unsupported_parameter";
        } else if((param.equals("reasoning_effort") || param.equals("reasoning.effort")) &&
            (value.equals("unsupported_value") || value.equals("unsupported_parameter") ||
             message.contains("not supported") || message.contains("does not support") ||
             message.contains("unsupported value") || message.contains("unsupported parameter")))code="effort_unavailable";
        else if(message.contains("reasoning_content"))code="continuation";
        else if(message.contains("tool_call_id"))code="tool_pair";
        else if(message.contains("tool_calls") || message.contains("tool_choice") ||
            ((param.equals("tools") || param.startsWith("tools[") || param.startsWith("tools.")) &&
             value.matches("invalid_type|invalid_tool|invalid_function_parameters|invalid_json_schema")))code="tool_format";
      }
    } catch(JSONException ignored){}
    if (http==429 && "insufficient_quota".equals(safe)) code="quota";
    if (http==200) code=switch(safe) {
      case "insufficient_quota" -> "quota";
      case "rate_limit_exceeded" -> "rate_limit";
      case "server_error" -> "unavailable";
      case "authentication_error","invalid_api_key" -> "auth";
      default -> code;
    };
    ModelFailure failure=new ModelFailure(code, http, wait);
    failure.providerCode=safe;
    return failure;
  }

  static ModelFailure classify(Exception problem) {
    if (problem instanceof ModelFailure) return (ModelFailure) problem;
    if (problem instanceof ProtocolException && problem.getMessage()!=null
        && problem.getMessage().toLowerCase(Locale.ROOT).contains("unexpected end of stream"))
      return new ModelFailure("incomplete_stream");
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

  static boolean rejectedBeforeGeneration(int status) {
    return switch(status) {
      case 400,401,403,404,413,415,422,429 -> true;
      default -> false;
    };
  }

  ModelFailure afterPost(boolean pending) {
    if (!pending || (http==200 && !planLimit && !temporary()) ||
        code.matches("truncated|refusal|response_limit|empty|unsupported_tool|context_limit|quota")) return this;
    return new ModelFailure("delivery_unknown",http,planLimit ? retryAfter : 0,planLimit);
  }

  JSONObject receipt() throws JSONException {
    JSONObject row = new JSONObject().put("code",code).put("http",http).put("providerCode",providerCode);
    if (planLimit && "delivery_unknown".equals(code)) row.put("planLimit",true);
    if (planRetryAt > 0) row.put("planRetryAt",planRetryAt);
    return row;
  }

  static String describeReceipt(JSONObject row,boolean zh) {
    String code = row.optString("code");
    String text = new ModelFailure(code).describe(zh);
    if ("delivery_unknown".equals(code) && row.optBoolean("planLimit"))
      text += zh ? " 服务方报告 ChatGPT 用量已达上限。" : " ChatGPT reported a usage limit.";
    else if (!"plan_limit".equals(code)) return text;
    long at = row.optLong("planRetryAt");
    if (at > 0) {
      java.text.DateFormat format = java.text.DateFormat.getDateTimeInstance(
          java.text.DateFormat.SHORT,java.text.DateFormat.MEDIUM,zh ? Locale.CHINA : Locale.US);
      text += (zh ? " 服务方建议重试时间：" : " Provider suggested retry time: ") + format.format(new java.util.Date(at));
    }
    return text;
  }

  boolean temporary() {
    return retryAfter != Long.MAX_VALUE
        && code.matches("core_start|core_receipt|core_request|core_response|core_event|core_timeout|core_closed|timeout|network|rate_limit|unavailable|incomplete_stream|protocol|io");
  }

  // One *undelivered* model request. Persist wall time for process restart,
  // then sleep on the monotonic clock. No prompt, reply or credentials.
  static final class Retry {
    int attempt, malformed;
    boolean planRepair,callRepair;
    long due;
    String reason="";
    static Retry restore(String saved,String proof) throws JSONException {
      Retry r=new Retry();
      if(saved==null)return r;
      JSONObject row=new JSONObject(saved);
      if(!proof.equals(row.getString("proof")))return r;
      r.attempt=row.getInt("attempt");
      r.malformed=row.getInt("malformed");
      r.planRepair=row.optBoolean("planRepair");
      r.callRepair=row.optBoolean("callRepair");
      r.due=row.getLong("due");
      r.reason=row.getString("reason");
      return r;
    }
    String save(String proof) throws JSONException {
      return new JSONObject().put("proof",proof).put("attempt",attempt)
          .put("callRepair",callRepair).put("planRepair",planRepair).put("malformed",malformed).put("due",due).put("reason",reason).toString();
    }
    long remaining(long now){return Math.max(0,due-now);}
    interface Pause { void sleep(long ms) throws InterruptedException; }
    static void await(long duration, java.util.function.LongSupplier monotonic,
        java.util.function.BooleanSupplier ownsRequest, Pause pause) throws InterruptedException, EOFException {
      long start=monotonic.getAsLong();
      while(ownsRequest.getAsBoolean()) {
        long left=duration-(monotonic.getAsLong()-start);
        if(left<=0)return;
        pause.sleep(Math.min(left,3_600_000L));
      }
      throw new EOFException();
    }
    // A rejected response never reached Core. Do not replay any tool output or widen scope.
    boolean scheduleRoom(ModelFailure failure,long now,boolean room) {
      // A definitive request rejection cannot be repaired by waiting.
      if (failure.http == 400 || failure.http == 422) return false;
      if(!room || !failure.code.equals("unsupported_tool") || failure.requestDiagnostic==null ||
          !failure.requestDiagnostic.has("callRejected"))return schedule(failure,now);
      if(callRepair)return false;
      callRepair=true;
      due=now;
      reason=failure.code;
      attempt++;
      return true;
    }
    boolean schedule(ModelFailure failure,long now) {
      if (failure.http == 400 || failure.http == 422) return false;
      if("empty_plan".equals(failure.code)) {
        if(planRepair)return false;
        planRepair=true;
        due=now;
        reason=failure.code;
        attempt++;
        return true;
      }
      if(!failure.temporary())return false;
      // A complete but incompatible protocol or a local I/O fault cannot
      // justify unbounded model spend. EOF and explicit stream loss are separate.
      switch(failure.code) {
        case "protocol", "io" -> {if(++malformed>2)return false;}
        case "network", "timeout", "incomplete_stream", "unavailable", "rate_limit" -> {}
        default -> {return false;}
      }
      long delay=Math.max(failure.retryAfter,Math.min(300_000L,1000L<<Math.min(attempt,9)));
      if(delay>Long.MAX_VALUE-now)return false;
      due=now+delay;
      reason=failure.code;
      attempt++;
      return true;
    }
  }

  String describe(boolean zh) {
    String text =
        switch (code) {
          case "delivery_unknown" -> zh ? "未能确认服务方是否已处理请求。继续可能重复计费。" :
              "The provider may have processed this request. Resuming could incur another charge.";
          case "effort_unavailable" -> zh ? "此模型不支持所选推理强度。请重新选择后发送。" : "This model doesn’t support the selected reasoning effort. Choose another level before sending.";
          case "folder" -> zh ? "连接文件夹已变化或不可用，请到模型连接重新选择并解锁。" : "Connection folder changed or unavailable. Reopen and unlock it in Connection.";
          case "auth" -> zh ? "模型服务拒绝了当前凭据或访问权限。" : "Model access was denied.";
          case "context_limit" ->
              zh ? "输入超过模型服务的限制。" : "The input exceeded the model service limit.";
          case "timeout" -> zh ? "等待模型响应超时。" : "The model request timed out.";
          case "network", "io", "rpc_connect", "rpc_stream_connect", "rpc_stream_lost", "rpc_stream_exhausted" ->
              zh ? "与模型服务的连接中断。" : "The connection to the model service failed.";
          case "tls" -> zh ? "模型服务的安全连接失败。" : "The secure connection to the model service failed.";
          case "media_interrupted" -> zh ? "图片传输中断，未使用缺图的请求继续。" : "The image transfer was interrupted. The request was not sent without it.";
          case "runtime_missing" -> zh ? "运行组件尚未就绪，未发送请求。" : "Runtime setup incomplete. No request sent.";
          case "checkpoint_missing" -> zh ? "找不到唯一的原任务记录，已暂停恢复。" : "Recovery paused because the original task could not be identified.";
          case "checkout_changed" -> zh ? "无法确认更新前的工程内容，已暂停恢复。" : "Recovery paused because the pre-update workspace could not be verified.";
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
          case "continuation" -> zh ? "模型服务拒绝了历史消息的 reasoning_content 字段。" : "Provider rejected the reasoning_content history field.";
          case "tool_pair" -> zh ? "模型服务拒绝了工具回执关联 ID。" : "Provider rejected tool_call_id.";
          case "image_input_unsupported" -> zh ? "当前模型不支持图片输入，请选择支持图片的模型。" : "This model does not accept images. Choose a model that supports image input.";
          case "model_unavailable" -> zh ? "当前连接不支持这个模型，请选择其他模型。" : "Choose another model for this connection.";
          case "tools_unsupported" -> zh ? "当前模型接口不支持工具调用。请切换到支持工具的连接或模型。" : "This endpoint doesn’t support tool calls. Choose a connection or model that supports tools.";
          case "tool_format" -> zh ? "当前模型接口不接受工具格式。" : "The endpoint rejected the tool format.";
          case "configuration" -> zh ? "无法加载模型连接配置。" : "The model connection could not be loaded.";
          case "plan_background" -> zh ? "请返回 Vivy，或在连接设置中允许后台使用 ChatGPT。" : "Return to Vivy or allow background ChatGPT usage in Connection.";
          case "plan_limit" -> zh ? "已达到 ChatGPT 用量限制。请查看 ChatGPT 设置中的用量。" : "ChatGPT limit reached. Review Usage in ChatGPT Settings.";
          case "plan_unavailable" -> zh ? "无法使用 ChatGPT 套餐，请检查账户授权。" : "ChatGPT plan unavailable. Check your account permissions.";
          case "quota" -> zh ? "模型服务额度不足。" : "Provider quota exhausted.";
          case "rate_limit" -> zh ? "模型服务已限流。" : "The model service is rate limiting requests.";
          case "response_limit" -> zh ? "模型响应过大，已停止读取。" : "The response exceeded the size limit.";
          case "truncated" -> zh ? "模型输出被截断。" : "The model stopped at its output limit.";
          case "incomplete_stream" -> zh ? "模型响应流提前中断。" : "The model stream ended prematurely.";
          case "refusal" -> zh ? "模型服务拒绝了本次请求。" : "The model declined this request.";
          case "empty_plan" -> zh ? "模型返回了空计划，进度已保存。" : "The model returned an empty plan. Progress saved.";
          case "empty" -> zh ? "模型没有返回工具调用或最终答复，已保留进度。" : "No tool call or final message arrived. Progress saved.";
          case "protocol" -> zh ? "无法识别模型接口返回的数据。" : "The model response format was invalid.";
          case "unsupported_tool", "invalid_decision" ->
              zh ? "未获得完整可用的操作指令。" : "The model did not return a valid action.";
          default -> zh ? "模型服务未能完成请求。" : "The model service could not complete the request.";
        };
    return text + (http >= 400 ? " HTTP " + http : "");
  }
}
