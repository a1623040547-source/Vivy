package app.vivy.android;

import org.json.*;

/** Limits for the pinned native profile. Gateway may route to a smaller model. */
final class ContextBudget {
  static final long NATIVE=272000;
  static long available(JSONArray rows,String model){
    if(rows!=null)for(int i=0;i<rows.length();i++){
      JSONObject row=rows.optJSONObject(i);
      if(row==null || !model.equals(row.optString("id")))continue;
      return row.optLong("context_window",row.optLong("context_length",0));
    }
    return 0;
  }
  static String config(long base,long routed){
    long window=NATIVE;
    if(base>0)window=Math.min(window,base);
    if(routed>0)window=Math.min(window,routed);
    // Native reserves 5% of the profile. Count the entire active context.
    long limit=Math.max(1,(window*95/100)*70/100);
    return "model_context_window="+window+"\nmodel_auto_compact_token_limit="+limit+"\n";
  }
}
