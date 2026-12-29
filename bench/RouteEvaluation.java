package app.vivy.android;

import java.util.*;
import org.json.*;

/** Offline comparison of saved selections. No transport, persistence, or request retry. */
final class RouteEvaluation {
  // Identity is local to one inventory. Refreshing the book invalidates all observations.
  static final class Candidate {
    final boolean current;
    final Set<String> inputs;
    private Candidate(boolean current,Set<String> inputs) {
      this.current=current;
      this.inputs=Collections.unmodifiableSet(inputs);
    }
  }

  // Internal keys are book IDs, never display labels. Only use caller-supplied local catalogues.
  static Map<String,Candidate> inventory(ConnectionBook book,Map<String,JSONArray> catalogs) throws Exception {
    Map<String,Candidate> out=new TreeMap<>();
    Iterator<String> ids=book.entries.keys();
    while(ids.hasNext()){
      String id=ids.next();
      JSONObject cfg=book.entries.getJSONObject(id);
      String model=ConnectionBook.safe(cfg,"model");
      if(model.isEmpty() || cfg.optString("token").isEmpty())continue;
      JSONObject summary=ConnectionCapabilities.describe(cfg,model,"",catalogs.get(id),false,null,false);
      JSONArray declared=summary.getJSONObject("model").optJSONArray("declaredInputs");
      Set<String> modes=new HashSet<>();
      if(declared!=null)for(int i=0;i<declared.length();i++)modes.add(declared.getString(i));
      out.put(id,new Candidate(id.equals(book.active()),modes));
    }
    return Collections.unmodifiableMap(out);
  }

  // Rates and scores are fractions. Cost uses a common unit per comparable task.
  record Evidence(String task,int trials,double adherence,double quality,double success,
                  long p95Millis,long costMicros,boolean toolsVerified) {
    boolean measured(){
      return trials>0 && fraction(adherence) && fraction(quality) && fraction(success)
          && p95Millis>0 && costMicros>=0;
    }
  }

  record Criteria(String task,Set<String> inputs,boolean tools,int minTrials,
                  double minAdherence,double minQuality,double minSuccess,long maxMillis,long maxMicros) {
    Criteria {
      if(task==null || task.trim().isEmpty() || inputs.isEmpty() || minTrials<1 ||
          !fraction(minAdherence) || !fraction(minQuality) || !fraction(minSuccess) ||
          maxMillis<=0 || maxMicros<0)throw new IllegalArgumentException();
      inputs=Collections.unmodifiableSet(new HashSet<>(inputs));
    }
    boolean accepts(Candidate c,Evidence e){
      return c.inputs.containsAll(inputs) && e!=null && task.equals(e.task) && e.measured()
          && (!tools || e.toolsVerified) && e.trials>=minTrials && e.adherence>=minAdherence
          && e.quality>=minQuality && e.success>=minSuccess && e.p95Millis<=maxMillis
          && e.costMicros<=maxMicros;
    }
  }

  private static boolean fraction(double d){return d>=0 && d<=1;}
  enum Reason { MANUAL, OFF, NO_BASELINE, KEEP, LOWER_COST, LOWER_LATENCY, QUALIFIED, ESCALATE, STOP }
  record Decision(Candidate candidate,Reason reason) {}

  // Optional opt-in is confined to this comparison. No work is submitted or applied.
  private final boolean enabled;
  RouteEvaluation(){this(false);}
  RouteEvaluation(boolean enabled){this.enabled=enabled;}

  Decision compare(Collection<Candidate> inventory,Map<Candidate,Evidence> evidence,Criteria criteria,
                   Candidate manual,Set<Candidate> failed,boolean uncertainWrite){
    Candidate current=null;
    for(Candidate c:inventory)if(c.current)current=c;
    if(uncertainWrite)return new Decision(null,Reason.STOP);
    if(manual!=null)return inventory.contains(manual) && !failed.contains(manual)
        ? new Decision(manual,Reason.MANUAL) : new Decision(null,Reason.STOP);
    if(!enabled)return failed.isEmpty()?new Decision(current,Reason.OFF):new Decision(null,Reason.STOP);
    if(current==null || !inventory.containsAll(failed))return new Decision(null,Reason.STOP);
    Evidence baseline=evidence.get(current);
    if(baseline==null || !criteria.task.equals(baseline.task) || !baseline.measured()
        || baseline.trials<criteria.minTrials)
      return failed.isEmpty()?new Decision(current,Reason.NO_BASELINE):new Decision(null,Reason.STOP);
    boolean escalate=!failed.isEmpty();
    boolean qualified=criteria.accepts(current,baseline);
    Candidate best=qualified && !escalate?current:null;
    Comparator<Evidence> order=Comparator.comparingLong(Evidence::costMicros).thenComparingLong(Evidence::p95Millis);
    Comparator<Evidence> strength=Comparator.comparingDouble(Evidence::success)
        .thenComparingDouble(Evidence::quality).thenComparingDouble(Evidence::adherence).reversed();
    if(escalate)order=strength.thenComparing(order);
    for(Candidate candidate:inventory){
      Evidence sample=evidence.get(candidate);
      if(failed.contains(candidate) || !criteria.accepts(candidate,sample))continue;
      if(escalate && failed.stream().anyMatch(previous->{
        Evidence prior=evidence.get(previous);
        return prior==null || !prior.measured() || !criteria.task.equals(prior.task)
            || prior.trials<criteria.minTrials || strength.compare(sample,prior)>=0;
      }))continue;
      if(best==null || order.compare(sample,evidence.get(best))<0)best=candidate;
    }
    if(best==null)return new Decision(null,Reason.STOP);
    return new Decision(best,escalate?Reason.ESCALATE:best==current?Reason.KEEP:!qualified?Reason.QUALIFIED:
        evidence.get(best).costMicros<baseline.costMicros?Reason.LOWER_COST:Reason.LOWER_LATENCY);
  }
}
