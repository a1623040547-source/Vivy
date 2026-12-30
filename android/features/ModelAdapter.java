package app.vivy.android;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.*;

// Versioned provider payload codec. The gateway owns authentication, host
// selection and TLS. Feature code can change message parts without seeing keys.
final class ModelAdapter {
  // SSE repeats envelope fields per fragment. Bound transport, one event and
  // retained payload separately. Only counters cross into diagnostics.
  static final class Transfer extends FilterInputStream {
    static final int EVENT=2*1024*1024, JSON=4*1024*1024, STREAM=64*1024*1024;
    volatile int bytes, chars;
    int line;
    final boolean sse;
    Transfer(InputStream in,boolean sse){super(in);this.sse=sse;}
    public int read() throws IOException {
      int b=super.read();
      if(b>=0){account(1);if(sse)scan(b);}
      return b;
    }
    private void account(int n)throws ModelFailure {
      bytes+=n;
      if(bytes>(sse?STREAM:JSON))throw limit(sse?"transport":"json");
    }
    private void scan(int b)throws ModelFailure {
      if(b==10 || b==13)line=0;
      else if(++line>EVENT)throw limit("event");
    }
    public int read(byte[] b,int off,int len)throws IOException {
      int n=super.read(b,off,Math.min(len,(sse?STREAM:JSON)-bytes+1));
      if(n>0){
        account(n);
        if(sse)for(int i=off;i<off+n;i++)scan(b[i]);
      }
      return n;
    }
    void retain(int n)throws ModelFailure {
      chars+=n;
      if(chars>1024*1024)throw limit("payload");
    }
  }
  static ModelFailure limit(String stage) {
    ModelFailure e=new ModelFailure("response_limit");
    e.providerCode=stage;
    return e;
  }

  static void encode(String family, String model, JSONObject body, Object prompt) throws Exception {
    JSONArray messages =
        prompt instanceof JSONArray
            ? (JSONArray) prompt
            : new JSONArray().put(new JSONObject().put("role", "user").put("content", prompt));
    if (messages.length() == 0 || messages.length() > 64) throw new JSONException("Invalid turns");
    for (int i = 0; i < messages.length(); i++) {
      JSONObject m = messages.getJSONObject(i);
      if (!m.getString("role").matches("system|user|assistant")
          || !(m.get("content") instanceof String)
          || m.length() != 2) throw new JSONException("Unexpected message fields");
    }
    if (family.equals("gemini")) {
      JSONArray contents = new JSONArray();
      for (int i = 0; i < messages.length(); i++) {
        JSONObject message = messages.getJSONObject(i);
        String role = message.getString("role");
        JSONObject part =
            new JSONObject()
                .put(
                    "parts",
                    new JSONArray()
                        .put(new JSONObject().put("text", message.getString("content"))));
        if ("system".equals(role)) body.put("systemInstruction", part);
        else contents.put(part.put("role", "assistant".equals(role) ? "model" : "user"));
      }
      body.put("contents", contents)
          .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
      return;
    }
    body.put("messages", messages);
    if (family.equals("openai")
        && model.matches("gpt-(4o|4\\.1|5)(-.*)?")
        && "system".equals(messages.getJSONObject(0).optString("role"))) {
      String prefix = model + "\n" + messages.getJSONObject(0).getString("content");
      body.put(
          "prompt_cache_key",
          "vivy-" + Gateway.hash(prefix.getBytes(StandardCharsets.UTF_8)).substring(0, 32));
    }
  }

  private static JSONObject object(String text) throws JSONException {
    JSONTokener parser = new JSONTokener(text);
    Object value = parser.nextValue();
    if (!(value instanceof JSONObject) || parser.nextClean() != 0)
      throw new JSONException("Expected one object");
    return (JSONObject) value;
  }

  static JSONObject response(byte[] bytes, boolean gemini) throws Exception {
    String text =
        StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().trim();
    if (text.startsWith("data:") || text.startsWith("event:") || text.startsWith(":"))
      return stream(new ByteArrayInputStream(bytes), gemini);
    if (text.isEmpty()) throw new ModelFailure("empty");
    return object(text);
  }

  static String content(String family, JSONObject r) throws Exception {
    Parts parts = new Parts(family.equals("gemini"));
    parts.append(r, false);
    return parts.result();
  }

  // Only explicitly registered calls may reach the worker. Reasoning stays in
  // the provider's private continuation and is never treated as an action.
  // The provider and the core must see the same names and argument shapes.
  private static final class Parts {
    java.util.Set<String> names;
    final boolean gemini;
    final StringBuilder text = new StringBuilder();
    boolean finished, expectsCall, hasContinuation;
    final StringBuilder reasoning = new StringBuilder();
    final java.util.TreeMap<Integer,Fragment> calls=new java.util.TreeMap<>();
    private static final class Fragment {
      String id;
      final StringBuilder name=new StringBuilder(),args=new StringBuilder();
    }

    int retained(){
      int n=text.length()+reasoning.length();
      for(Fragment f:calls.values())n+=f.args.length()+f.name.length();
      return n;
    }

    JSONObject normalized() throws Exception {
      JSONObject message=new JSONObject();
      if (gemini) return message.put("parts",new JSONArray().put(new JSONObject().put("text",result())));
      if (!calls.isEmpty() || expectsCall) {
        if (!finished) throw new ModelFailure("incomplete_stream");
        if (calls.isEmpty()) throw ModelFailure.rejected(ModelFailure.RejectedCall.EMPTY);
        JSONArray out=new JSONArray();
        for (int i=0;i<calls.size();i++) {
          Fragment part=calls.get(i);
          if (part==null || part.id==null || !part.id.matches("[a-zA-Z0-9_.:-]{1,200}"))
            throw ModelFailure.rejected(ModelFailure.RejectedCall.ID);
          if(names==null || !names.contains(part.name.toString())) throw ModelFailure.rejected(ModelFailure.RejectedCall.NAME);
          JSONObject fn=new JSONObject().put("name",part.name.toString()).put("arguments",part.args.toString());
          out.put(new JSONObject().put("id",part.id).put("type","function").put("function",fn));
        }
        message.put("tool_calls",out).put("content",text.toString().trim().isEmpty() ? JSONObject.NULL : text.toString());
      } else message.put("content",result());
      if (!gemini && hasContinuation) message.put("reasoning_content",reasoning.toString());
      return message;
    }

    void collect(JSONArray rows, boolean streaming) throws Exception {
      for (int i=0;i<rows.length();i++) {
        JSONObject row=rows.getJSONObject(i);
        int index=row.optInt("index",streaming && rows.length()>1 ? -1 : i);
        if (index<0 || index>=8 || (!streaming && index!=i) || !"function".equals(row.optString("type","function")))
          throw ModelFailure.rejected(ModelFailure.RejectedCall.INDEX);
        Fragment part=calls.computeIfAbsent(index,unused->new Fragment());
        if (!row.isNull("id") && !row.optString("id").isEmpty()) {
          if (part.id!=null && !part.id.equals(row.getString("id"))) throw ModelFailure.rejected(ModelFailure.RejectedCall.CHANGED_ID);
          part.id=row.getString("id");
        }
        JSONObject f=row.optJSONObject("function");
        if (f==null) continue;
        if (!f.isNull("name")) part.name.append(f.getString("name"));
        if (!f.isNull("arguments")) {
          if (!(f.opt("arguments") instanceof String)) throw new ModelFailure("protocol");
          part.args.append(f.getString("arguments"));
        }
        if (part.name.length()>64) throw limit("tool_name");
        if (part.args.length()>128000) throw limit("tool_args");
      }
    }
    JSONObject usage;

    Parts(boolean gemini) {
      this.gemini = gemini;
    }

    String result() throws ModelFailure {
      String value = text.toString();
      if (value.trim().isEmpty()) throw new ModelFailure(reasoning.length()>0 ? "reasoning_only" : "empty");
      return value;
    }

    void append(JSONObject r, boolean streaming) throws Exception {
      if (!r.isNull("error")) throw ModelFailure.service(200, r.optString("error"), null);
      JSONObject feedback = r.optJSONObject("promptFeedback");
      if (feedback != null && !feedback.isNull("blockReason")) throw new ModelFailure("refusal");
      String key = gemini ? "usageMetadata" : "usage";
      if (r.optJSONObject(key) != null) usage = r.getJSONObject(key);
      JSONArray choices = r.optJSONArray(gemini ? "candidates" : "choices");
      if (choices == null || choices.length() == 0) {
        if (streaming && (r.has(key) || r.length()==0 || choices!=null)) return;
        throw new ModelFailure("protocol");
      }
      JSONObject choice = choices.getJSONObject(0);
      if (choice.optInt("index", 0) != 0 || finished) throw new ModelFailure("protocol");
      String reason = gemini ? "finishReason" : "finish_reason";
      if (!choice.isNull(reason)) {
        switch (choice.optString(reason).toLowerCase(Locale.ROOT)) {
          case "length", "max_tokens", "max_output_tokens" -> throw new ModelFailure("truncated");
          case "content_filter", "safety", "blocklist", "recitation", "prohibited_content" ->
              throw new ModelFailure("refusal");
          case "function_call" -> throw ModelFailure.rejected(ModelFailure.RejectedCall.FORMAT);
          case "tool_calls" -> { finished = true; expectsCall = true; }
          case "insufficient_system_resource" -> throw new ModelFailure("unavailable");
          case "stop", "end_turn" -> finished = true;
          case "" -> {}
          default -> throw new ModelFailure("protocol");
        }
      }
      JSONObject message =
          choice.optJSONObject(gemini ? "content" : streaming ? "delta" : "message");
      if (message == null && streaming && finished) return;
      if (message == null) throw new ModelFailure("protocol");
      if (!message.isNull("refusal") && !message.optString("refusal").isEmpty())
        throw new ModelFailure("refusal");
      JSONArray calls = message.optJSONArray("tool_calls");
      if (!gemini && message.opt("reasoning_content") instanceof String) {
        hasContinuation=true;
        reasoning.append(message.getString("reasoning_content"));
      }
      if (calls!=null && calls.length()!=0) collect(calls, streaming);
      if (!message.isNull("function_call") || (!message.isNull("tool_calls") && calls==null))
        throw ModelFailure.rejected(ModelFailure.RejectedCall.FORMAT);
      Object content = message.opt(gemini ? "parts" : "content");
      if (content instanceof String) text.append(content);
      else if (content instanceof JSONArray blocks) {
        for (int i = 0; i < blocks.length(); i++) {
          JSONObject part = blocks.getJSONObject(i);
          if (part.optBoolean("thought")) continue;
          if (!part.isNull("functionCall")) throw ModelFailure.rejected(ModelFailure.RejectedCall.FORMAT);
          String type = part.optString("type", "text");
          if (type.equals("refusal")) throw new ModelFailure("refusal");
          if (type.matches("text|output_text") && part.opt("text") instanceof String)
            text.append(part.getString("text"));
        }
      }
    }
  }

  // Consume complete events across arbitrary byte boundaries. An interrupted
  // stream can never publish a partial action, even if its prefix is valid JSON.
  static JSONObject stream(InputStream input, boolean gemini) throws Exception {
    return stream(input,gemini,null);
  }

  static JSONObject stream(InputStream input,boolean gemini,java.util.Set<String> names)throws Exception {
    return stream(input,gemini,names,null);
  }

  static JSONObject stream(InputStream input,boolean gemini,java.util.Set<String> names,
      java.util.function.Consumer<String> progress)throws Exception {
    Transfer meter=input instanceof Transfer t?t:new Transfer(input,true);
    BufferedReader reader =
        new BufferedReader(new InputStreamReader(meter, StandardCharsets.UTF_8.newDecoder()));
    Parts parts = new Parts(gemini);
    parts.names=names;
    StringBuilder event = new StringBuilder();

    while (true) {
      String line = reader.readLine();

      if (line != null && !line.isEmpty()) {
        if (line.startsWith("data:")) {
          if(event.length()+line.length()>Transfer.EVENT)throw limit("event");
          if (event.length() > 0) event.append('\n');
          event.append(line, line.startsWith("data: ") ? 6 : 5, line.length());
        }
        continue;
      }
      if (event.length() > 0) {
        String data = event.toString().trim();
        event.setLength(0);
        if (data.equals("[DONE]")) break;
        if (!data.isEmpty()) {
          int before=parts.text.length();
          int previous=parts.retained();
          JSONObject item;
          try {item=object(data);}
          catch(JSONException broken) {
            if(line==null)throw new ModelFailure("incomplete_stream");
            throw broken;
          }
          parts.append(item, true);
          meter.retain(parts.retained()-previous);
          if(progress!=null && parts.text.length()>before) progress.accept(parts.text.substring(before));
        }
      }
      if (line == null) {
        if (!parts.finished) throw new ModelFailure("incomplete_stream");
        break;
      }
    }
    JSONObject message = parts.normalized();
    return new JSONObject()
        .put(gemini ? "usageMetadata" : "usage", parts.usage)
        .put(
            gemini ? "candidates" : "choices",
            new JSONArray().put(new JSONObject().put(gemini ? "content" : "message", message)
                .put(gemini ? "finishReason" : "finish_reason",message.has("tool_calls") ? "tool_calls" : "stop")));
  }
}
