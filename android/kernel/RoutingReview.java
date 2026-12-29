package app.vivy.android;

import java.util.*;
import org.json.*;

/** Local readiness for a read-only text task. No model ranking from names or chat history. */
final class RoutingReview {
  enum Gap { CURRENT_DEFAULT, ALTERNATIVE, TEXT_INPUT, PAIRED_RESULTS }
  enum Input { NO_DEFAULT, UNKNOWN, NON_TEXT, TEXT }
  record Row(String label,boolean current,Input input) {}
  final List<Row> rows=new ArrayList<>();
  final List<String> additional=new ArrayList<>();
  final Gap gap;

  RoutingReview(List<ConnectionBook.DefaultModel> defaults,JSONArray activeCatalog) {
    boolean current=false,activeText=false;
    int configured=0;
    String selected="";
    for(var saved:defaults){
      String model=saved.model();
      Input input=Input.NO_DEFAULT;
      if(!model.isEmpty()){
        configured++;
        input=Input.UNKNOWN;
        if(saved.current()){
          current=true;
          selected=model;
          JSONArray modes=ConnectionCapabilities.declaredInputs(model,activeCatalog);
          if(modes.length()>0)input=Input.NON_TEXT;
          for(int i=0;i<modes.length();i++)if("text".equals(modes.optString(i))){
            input=Input.TEXT;
            activeText=true;
          }
        }
      }
      rows.add(new Row(saved.label(),saved.current(),input));
    }
    // Cached alternatives belong only to the active connection, even with same-name models.
    Set<String> seen=new HashSet<>();
    for(int i=0;current && activeCatalog!=null && i<activeCatalog.length();i++){
      JSONObject row=activeCatalog.optJSONObject(i);
      if(row==null)continue;
      String id=row.optString("id");
      if(id.isEmpty() || id.equals(selected) || !seen.add(id))continue;
      JSONArray modes=row.optJSONArray("input_modalities");
      for(int j=0;modes!=null && j<modes.length();j++)if("text".equals(modes.optString(j))){
        additional.add(id);
        break;
      }
    }
    // No device ledger currently binds independent cost, timing and task outcomes
    // to these connections. Even two declared text models cannot authorize switching.
    gap=!current ? Gap.CURRENT_DEFAULT : configured+additional.size()<2 ? Gap.ALTERNATIVE :
        !activeText || additional.isEmpty() ? Gap.TEXT_INPUT : Gap.PAIRED_RESULTS;
  }
}
