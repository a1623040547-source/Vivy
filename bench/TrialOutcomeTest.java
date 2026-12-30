package app.vivy.android;
import org.json.*;

final class TrialOutcomeTest {
  public static void main(String[] args) throws Exception {
    JSONArray controls=new JSONArray("[{op:actionable,selector:copy,criterion:1}]");
    JSONArray observed=new JSONArray("[{op:expect,selector:output,text:sample,criterion:1}]");
    for(boolean live:new boolean[]{true,false}) {
      TrialEvidence trial=new TrialEvidence(null,false);
      JSONArray none=new JSONArray();
      if(trial.gaps(1,live?none:controls,live?controls:none).length()!=1 ||
          trial.witnesses(true).length()!=0) throw new AssertionError("actionable claimed an outcome");
      if(trial.gaps(1,controls,observed).length()!=0 ||
          trial.witnesses(true).length()!=1)throw new AssertionError("lost observed outcome");
    }
    TrialEvidence staged=new TrialEvidence(null,true);
    if(staged.gaps(1,controls,observed).length()!=1)throw new AssertionError("uninstalled");
    System.out.println("Trial coverage: enabled alone cannot satisfy a result criterion");
  }
}
