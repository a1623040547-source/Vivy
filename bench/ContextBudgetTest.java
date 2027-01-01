package app.vivy.android;

import org.json.*;

public final class ContextBudgetTest {
  static void check(long base,long routed,long window,long threshold){
    String expected="model_context_window="+window+"\nmodel_auto_compact_token_limit="+threshold+"\n";
    if(!expected.equals(ContextBudget.config(base,routed))) throw new AssertionError(expected);
  }
  public static void main(String[] args)throws Exception{
    JSONArray rows=new JSONArray().put(new JSONObject().put("id","small").put("context_length",32000));
    check(ContextBudget.available(rows,"missing"),0,272000,180880);
    check(ContextBudget.available(rows,"small"),0,32000,21280);
    check(1000000,16000,16000,10640);
    check(20000,64000,20000,13300);
    System.out.println("Context budget passed");
  }
}
