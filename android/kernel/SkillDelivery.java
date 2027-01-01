package app.vivy.android;

import org.json.*;

/** A verified effect, never its arguments, credentials or raw result. */
final class SkillDelivery {
  static final String PREFIX = "skill:";
  private SkillDelivery() {}

  private static String canonical(Object value,int depth) throws JSONException {
    if(depth>26)throw new JSONException("Argument nesting");
    if(value instanceof JSONObject) {
      JSONObject obj=(JSONObject)value;
      java.util.TreeSet<String> keys=new java.util.TreeSet<>();
      for(java.util.Iterator<String> it=obj.keys();it.hasNext();)keys.add(it.next());
      java.util.StringJoiner fields=new java.util.StringJoiner(",","{","}");
      for(String k:keys)fields.add(JSONObject.quote(k)+":"+canonical(obj.get(k),depth+1));
      return fields.toString();
    }
    if(value instanceof JSONArray) {
      JSONArray list=(JSONArray)value;
      java.util.StringJoiner items=new java.util.StringJoiner(",","[","]");
      for(int i=0;i<list.length();i++)items.add(canonical(list.get(i),depth+1));
      return items.toString();
    }
    return value instanceof String ? JSONObject.quote((String)value) : String.valueOf(value);
  }

  static String digest(JSONObject arguments) throws JSONException {
    try {
      byte[] data=canonical(arguments,0).getBytes(java.nio.charset.StandardCharsets.UTF_8);
      return new java.math.BigInteger(1,java.security.MessageDigest.getInstance("SHA-256").digest(data)).toString(16);
    } catch(java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
  }

  static boolean owner(JSONObject task, JSONObject call, String thread, String id) {
    return call != null && !call.optBoolean("ended") && !task.optBoolean("userStopped")
        && "Running".equals(task.optString("status")) && !thread.isEmpty()
        && thread.equals(task.optString("thread")) && thread.equals(call.optString("thread"))
        && !id.isEmpty() && id.equals(task.optString("taskId")) && id.equals(call.optString("taskId"))
        && !call.optString("operation").isEmpty()
        && call.optString("operation").equals(task.optString("inFlightOp"));
  }

  static String phase(JSONObject spec, JSONObject result) throws JSONException {
    String code=result.optString("code");
    if(code.matches("declined|cancelled|canceled"))return "cancelled";
    if(code.matches("partial|uncertain|unconfirmed"))return "uncertain";
    if(!Boolean.TRUE.equals(result.opt("ok")))return "failed";
    if(!"receipt".equals(spec.optString("evidence")))return "completed";
    if(!Boolean.TRUE.equals(result.opt("verified")) || result.has("error") || !code.isEmpty()
        || result.optBoolean("userReported"))return "uncertain";
    String field=spec.optString("proof");
    JSONObject outputs=spec.optJSONObject("outputs");
    JSONArray expected=spec.optJSONArray("expected");
    if(outputs==null || expected==null || !(result.opt(field) instanceof String))return "uncertain";
    String format=outputs.optString(field), value=result.getString(field);
    if("revision".equals(format) ? !value.matches("[a-fA-F0-9]{40}([a-fA-F0-9]{24})?")
        : !("id".equals(format) && value.matches("[a-zA-Z0-9_-]{1,96}")))return "uncertain";
    for(int i=0;i<expected.length();i++)
      if(expected.getString(i).equals(result.optString("status")))return "completed";
    return "uncertain";
  }

  static boolean stage(JSONObject task, JSONObject call, JSONObject spec, JSONObject result,
      String token, String before, String span, String target, long epoch) throws JSONException {
    if (target==null || target.isEmpty() || call == null || call != task.optJSONObject("skillCall")
        || !owner(task,call,task.optString("thread"),task.optString("taskId"))
        || token.isEmpty() || before == null || before.isEmpty() || span == null || span.isEmpty()
        || task.optBoolean("manual") || task.optBoolean("sentMedia") || task.has("scheduledRoutine")
        || !"completed".equals(phase(spec,result)) || result.optBoolean("sourceEdited")
        || !"receipt".equals(spec.optString("evidence")) || call.optLong("effectEpoch",-1)!=epoch)
      return false;
    String ns=call.getString("namespace"), action=call.getString("action"), op=call.getString("operation");
    String prefix="skill."+ns+"."+action+".";
    if (!op.startsWith(prefix) || !op.substring(prefix.length()).matches("[0-9a-f]{32}")) return false;
    String field=spec.getString("proof"), format=spec.getJSONObject("outputs").getString(field);
    String value=result.optString(field), status=result.optString("status");
    if(!"revision".equals(format))return false;
    JSONObject receipt=new JSONObject().put("namespace",ns).put("action",action).put("ok",true)
        .put("verified",true).put("status",status).put(field,value);
    JSONObject outputs=spec.getJSONObject("outputs");
    for(java.util.Iterator<String> it=outputs.keys();it.hasNext();) {
      String k=it.next(), kind=outputs.optString(k);
      if(receipt.has(k))continue;
      if(("boolean".equals(kind) && result.opt(k) instanceof Boolean)
          || ("revision".equals(kind) && result.optString(k).matches("[a-fA-F0-9]{40}([a-fA-F0-9]{24})?")))
        receipt.put(k,result.get(k));
    }
    JSONObject cp=new JSONObject(task.getJSONObject("checkpoint").toString());
    JSONObject turn=cp.getJSONObject("turn");
    JSONArray done=turn.optJSONArray("completed");
    if(done==null)turn.put("completed",done=new JSONArray());
    for(int i=0;i<done.length();i++)if(op.equals(done.optString(i)))return false;
    JSONObject prior=turn.optJSONObject("skillReceipts");
    if(prior==null)turn.put("skillReceipts",prior=new JSONObject());
    done.put(op);
    prior.put(op,receipt);
    if(cp.toString().length()>22000)return false;
    JSONObject delivery=new JSONObject().put("before",before).put("call",span).put("token",token)
        .put("target",target).put("id",call.getString("callId")).put("op",op).put("receipt",receipt);
    call.put("outbox",delivery);
    task.put("checkpoint",cp);
    task.remove("inFlightOp");
    return true;
  }

  static boolean matches(JSONObject task, JSONObject marker, String key, String thread, long epoch,
      JSONObject bindings) throws JSONException {
    JSONObject call=task.getJSONObject("skillCall");
    String ns=call.getString("namespace"), op=call.getString("operation");
    JSONObject turn=task.getJSONObject("checkpoint").getJSONObject("turn");
    JSONObject saved=turn.getJSONObject("skillReceipts").getJSONObject(op);
    JSONObject receipt=marker.getJSONObject("receipt");
    if(!ns.equals(receipt.getString("namespace")) || !call.getString("action").equals(receipt.getString("action"))
        || !Boolean.TRUE.equals(receipt.opt("ok")) || !Boolean.TRUE.equals(receipt.opt("verified")))return false;
    if(!confirmed(saved,receipt))return false;
    JSONArray done=turn.getJSONArray("completed");
    boolean recorded=false;
    for(int i=0;i<done.length();i++)if(op.equals(done.optString(i)))recorded=true;
    return recorded && call.optBoolean("ended") && "completed".equals(call.optString("phase"))
        && !task.optBoolean("userStopped") && !task.has("inFlightOp")
        && thread.equals(task.getString("thread")) && thread.equals(call.getString("thread"))
        && task.getString("taskId").equals(call.getString("taskId"))
        && epoch==call.getLong("effectEpoch") && bindings.getString(ns).equals(call.getString("binding"))
        && key.equals(marker.getString("token")) && op.equals(marker.getString("op"))
        && call.getString("callId").equals(marker.getString("id"));
  }

  private static boolean confirmed(JSONObject saved, JSONObject receipt) throws JSONException {
    if((saved.has("ok") && !Boolean.TRUE.equals(saved.opt("ok"))) || saved.has("code") || saved.optBoolean("userReported") || saved.has("error"))return false;
    for(java.util.Iterator<String> it=receipt.keys();it.hasNext();) {
      String k=it.next();
      if(!receipt.get(k).equals(saved.opt(k)))return false;
    }
    return true;
  }

  // Native application calls bypass the JS checkpoint. Keep only the committed
  // identity and revision, never the document, display name or edit text.
  static JSONObject application(JSONObject args, JSONObject result,String token,String before,
      String span,long epoch) throws JSONException {
    String action=args.optString("action"), id=args.optString("id");
    if(id.isEmpty() || token.isEmpty() || before==null || before.isEmpty() || span.isEmpty()
        || (result.has("ok") && !Boolean.TRUE.equals(result.opt("ok")))
        || result.has("error") || result.has("code") || !action.matches("create|update|rollback|remove"))return null;
    JSONObject receipt=new JSONObject();
    if(action.equals("remove")) {
      if(!id.equals(result.optString("removed")) || args.optString("revision").isEmpty())return null;
      receipt.put("removed",id);
    } else {
      if(!id.equals(result.optString("id")) || !Boolean.TRUE.equals(result.opt("registered"))
          || !Boolean.TRUE.equals(result.opt("enabled")) || !result.optString("revision").matches("[a-f0-9]{64}"))
        return null;
      receipt.put("id",id).put("registered",true).put("enabled",true)
          .put("revision",result.getString("revision")).put("version",result.getString("version"));
    }
    return new JSONObject().put("application",id).put("action",action).put("target",digest(args))
        .put("call",span).put("token",token).put("before",before).put("epoch",epoch).put("receipt",receipt);
  }

  static boolean currentApplication(JSONObject marker,String token,long epoch,JSONObject records,String source)
      throws JSONException {
    if(!token.equals(marker.getString("token")) || marker.getLong("epoch")!=epoch)return false;
    String id=marker.getString("application");
    JSONObject receipt=marker.getJSONObject("receipt");
    if("remove".equals(marker.getString("action")))
      return !records.has(id) && id.equals(receipt.getString("removed"));
    JSONObject entry=records.optJSONObject(id);
    return entry!=null && entry.optBoolean("enabled") && source.equals(entry.optString("source"))
        && id.equals(receipt.getString("id")) && receipt.getString("revision").equals(entry.getString("digest"))
        && receipt.getString("version").equals(entry.getString("version"));
  }

  static boolean restore(JSONArray rows, JSONObject marker, String before) throws JSONException {
    return restore(rows,marker,before,false);
  }

  static boolean restore(JSONArray rows, JSONObject marker, String before, boolean historical) throws JSONException {
    String span=marker.getString("call");
    if(span.isEmpty() || !marker.getString("before").equals(before))return false;
    JSONObject receipt=marker.getJSONObject("receipt"), output=null;
    boolean found=false;
    for(int i=0;i<rows.length();i++) {
      JSONObject row=rows.getJSONObject(i);
      boolean app=marker.has("application");
      if(!span.equals(row.optString("call_id"))) {
        if(app && found && row.optString("type").endsWith("_call") && (!historical || output==null))return false;
        continue;
      }
      if("function_call".equals(row.optString("type"))) {
        if(found || !(app?"vivy_application":"skill_call").equals(row.optString("name")))return false;
        JSONObject args=new JSONObject(row.getString("arguments"));
        if(!marker.getString("target").equals(digest(args)))return false;
        if(app) {
          if(!marker.getString("application").equals(args.optString("id"))
              || !marker.getString("action").equals(args.optString("action")))return false;
        } else if(!receipt.getString("namespace").equals(args.optString("namespace"))
            || !receipt.getString("action").equals(args.optString("action")))return false;
        found=true;
      } else if(found && output==null && "function_call_output".equals(row.optString("type"))) {
        output=row;
      } else return false;
    }
    if(!found)return false;
    String text=receipt.toString();
    if(output==null)rows.put(new JSONObject().put("type","function_call_output").put("call_id",span).put("output",text));
    else {
      String old=output.optString("output");
      if(!old.isEmpty() && !old.equals("aborted") && !old.equals("unconfirmed")) {
        // A complete result can reach Core before the next provider request.
        // Keep that richer observation byte-for-byte if its proof agrees.
        try { return confirmed(new JSONObject(old),receipt); }
        catch(JSONException malformed) { return false; }
      }
      output.put("output",text);
    }
    return true;
  }
}
