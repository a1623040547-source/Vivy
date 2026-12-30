package app.vivy.android;

import java.time.Instant;
import java.util.Set;
import org.json.JSONObject;

/** JVM fixtures. No Android service, real records, permission changes or device needed. */
public final class HealthStepsTest {
  private static final long END = Instant.parse("2026-03-08T03:30:00-07:00").toEpochMilli();
  private static final long START = Instant.parse("2026-03-08T01:30:00-08:00").toEpochMilli();
  private static final String SOURCE = "qa.fixture.synthetic";
  private static JSONObject input() throws Exception {
    return new JSONObject().put("source",SOURCE).put("startMs",START).put("endMs",END);
  }
  private static void check(boolean condition) {
    if (!condition) throw new AssertionError();
  }
  private static void invalid(JSONObject input) {
    check(StepWindow.Companion.parse(input,END)==null);
  }

  public static void main(String[] args) throws Exception {
    var policy=StepWindow.Companion;
    var input=input();
    var window=policy.parse(input,END);
    check(!window.getRequest() && window.getEnd()-window.getStart()==3600000L);
    input.put("source","other.app").put("endMs",END+1);
    check(window.getSource().equals(SOURCE) && window.getEnd()==END);
    check(policy.parse(input().put("requestPermission",true),END).getRequest());
    check(policy.parse(input().put("source","android"),END)!=null);
    invalid(input().put("requestPermission","true"));
    invalid(input().put("recordType","distance"));
    invalid(input().put("sources","*"));
    for(String id:new String[]{"","*","one","com..app","qa.\napp","qa.foo/bar","a."+"b".repeat(254)})
      invalid(input().put("source",id));
    invalid(input().put("startMs",END));
    invalid(input().put("endMs",END+1));
    invalid(input().put("startMs",END-30L*86400000L-1));
    invalid(input().put("startMs",String.valueOf(START)));
    invalid(input().put("startMs",START+0.1));
    invalid(input().put("source",JSONObject.NULL));
    var ok=window.result(160L,Set.of(SOURCE));
    check(ok.length()==3 && ok.getString("status").equals("ok") && ok.getLong("steps")==160);
    check(ok.getString("unit").equals("count") && !ok.toString().contains(SOURCE));
    check(window.result(0L,Set.of(SOURCE)).getLong("steps")==0 && policy.hasData(ok));
    var empty=window.result(null,Set.of());
    check(empty.getString("status").equals("no_data") && policy.hasData(empty) && !empty.has("steps"));
    for(Set<String> origins:java.util.List.of(Set.<String>of(),Set.of("other.app"),Set.of(SOURCE,"other.app"))){
      var answer=window.result(12L,origins);
      check(answer.getString("reason").equals("source_mismatch") && !answer.has("steps"));
    }
    check(window.result(-1L,Set.of(SOURCE)).getString("reason").equals("invalid_measure"));
    System.out.println("PASS step total bounds, DST, exact source, strict arguments, missing vs zero, privacy");
  }
}
