package app.vivy.android;

import java.util.*;
import java.nio.file.Path;
import static app.vivy.android.RouteEvaluation.*;

/** One offline rehearsal. A proposal is bound to a particular inventory and task.
 * There is no transport, credential lookup, retry or persisted authorization. */
final class ManualRoute {
  enum State { OFF, NO_OUTCOME, UNSAFE, NO_BASELINE, NO_GAIN, NO_VALIDATION, REGRESSION, READY, ENABLED }
  private State state=State.OFF;
  private Map<String,Candidate> snapshot=Map.of();
  private String task,choice;

  State initialize(RouteReplay.Cohort c,Map<String,Candidate> inventory,Criteria rule) {
    disable();
    if(c.selectionOnly())return state=State.NO_OUTCOME;
    if(c.duplicates>0 || c.unresolved>0)return state=State.UNSAFE;
    Decision decision=c.compare(inventory,rule);
    if(decision.reason()==Reason.NO_BASELINE)return state=State.NO_BASELINE;
    if(decision.reason()!=Reason.LOWER_COST && decision.reason()!=Reason.LOWER_LATENCY)
      return state=State.NO_GAIN;
    String winner=inventory.entrySet().stream().filter(e->e.getValue()==decision.candidate())
        .findFirst().orElseThrow().getKey();
    // Use disjoint, paired validation only as a veto. Never shop for a new winner on it.
    if(c.holdout.size()<rule.minTrials() || !c.runs.get(c.base).keySet().containsAll(c.holdout)
        || !c.runs.get(winner).keySet().containsAll(c.holdout))return state=State.NO_VALIDATION;
    Evidence before=c.summary(c.base,c.holdout).evidence(),after=c.summary(winner,c.holdout).evidence();
    if(!rule.accepts(inventory.get(c.base),before) || !rule.accepts(inventory.get(winner),after)
        || after.success()<before.success() || after.quality()<before.quality()
        || after.adherence()<before.adherence() || after.costMicros()>before.costMicros()
        || after.p95Millis()>before.p95Millis()
        || (after.costMicros()==before.costMicros() && after.p95Millis()==before.p95Millis()))
      return state=State.REGRESSION;
    snapshot=Map.copyOf(inventory);
    task=c.task;
    choice=winner;
    return state=State.READY;
  }

  void disable(){
    state=State.OFF;
    snapshot=Map.of();
    task=choice=null;
  }

  boolean enable(Map<String,Candidate> live){
    if(!snapshot.equals(live))disable();
    if(state!=State.READY)return false;
    state=State.ENABLED;
    return true;
  }

  // Empty means no automatic override. The caller retains the user's selection.
  Optional<String> override(Map<String,Candidate> live,String requestTask,boolean manual){
    if(!snapshot.equals(live))disable();
    return state==State.ENABLED && !manual && task.equals(requestTask)
        ? Optional.of(choice) : Optional.empty();
  }

  public static void main(String[] args)throws Exception{
    if(args.length<2 || args.length>3 || !args[1].equals("--initialize") ||
        (args.length==3 && !args[2].equals("--enable")))
      throw new IllegalArgumentException("ManualRoute RECORDS --initialize [--enable]");
    for(var cohort:RouteReplay.read(Path.of(args[0])).values()){
      var live=RouteReplay.snapshot(cohort);
      ManualRoute route=new ManualRoute();
      State proposal=route.initialize(cohort,live,RouteReplay.criteria(cohort.task));
      boolean enabled=args.length==3 && route.enable(live);
      System.out.println("Offline "+cohort.task+" initialization="+proposal+" enabled="+enabled+
          " override="+route.override(live,cohort.task,false).orElse("none")+" providerCalls=0");
    }
  }
}
