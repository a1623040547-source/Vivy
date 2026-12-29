package app.vivy.android;

import java.util.*;
import org.json.*;
import static app.vivy.android.RouteEvaluation.*;

public final class RouteEvaluationTest {
  private static void check(boolean ok){if(!ok)throw new AssertionError();}
  private static Evidence score(int cost,int latency,double quality,double success) {
    return new Evidence("edit",20,.97,quality,success,latency,cost,true);
  }
  private static final Criteria task=new Criteria("edit",Set.of("image","text"),true,10,.9,.8,.9,5000,50);
  private static final Map<Candidate,Evidence> samples=new HashMap<>();

  public static void main(String[] args)throws Exception {
    ConnectionBook book=new ConnectionBook(null);
    Map<String,JSONArray> catalogs=new HashMap<>();
    List<String> ids=new ArrayList<>();
    for(int i=0;i<5;i++){
      book.update(new JSONObject().put("model","same-model").put("token","fixture-secret")
          .put("displayName","private").put("url","https://"+i+".invalid/v1/responses"),true,null);
      ids.add(book.active());
      if(i==0)continue;
      catalogs.put(book.active(),new JSONArray().put(new JSONObject().put("id","same-model")
          .put("input_modalities",i==1?new JSONArray("[text]"):new JSONArray("[image,text]"))));
    }
    String before=book.data.toString();
    Map<String,Candidate> list=RouteEvaluation.inventory(book,catalogs);
    check(list.size()==5 && !list.toString().contains("private") && !list.toString().contains("secret"));
    Candidate unknown=list.get(ids.get(0)), text=list.get(ids.get(1)), cheap=list.get(ids.get(2));
    Candidate strong=list.get(ids.get(3)), active=list.get(ids.get(4));
    Collection<Candidate> all=list.values();
    RouteEvaluation on=new RouteEvaluation(true);
    check(on.compare(all,samples,task,null,Set.of(),false).reason()==Reason.NO_BASELINE);
    samples.put(unknown,score(0,1,1,1));
    samples.put(text,score(0,1,1,1));
    samples.put(active,score(25,1500,.92,.96));
    samples.put(strong,score(40,900,.98,.99));
    for(Evidence bad:List.of(score(1,2,.79,1),score(1,2,.99,.89),score(-1,2,1,1),
        score(1,5001,1,1),score(51,2,1,1),score(1,2,Double.NaN,1),
        new Evidence("edit",20,.89,1,1,1,1,true),new Evidence("edit",20,1,1,1,1,1,false),
        new Evidence("review",20,1,1,1,1,1,true),new Evidence("edit",2,1,1,1,1,1,true))){
      samples.put(cheap,bad);
      check(on.compare(all,samples,task,null,Set.of(),false).reason()==Reason.KEEP);
    }
    samples.put(cheap,score(25,1000,.83,.92));
    check(on.compare(all,samples,task,null,Set.of(),false).reason()==Reason.LOWER_LATENCY);
    samples.put(cheap,score(8,1000,.83,.92));
    check(new RouteEvaluation().compare(all,samples,task,null,Set.of(),false).equals(new Decision(active,Reason.OFF)));
    check(on.compare(all,samples,task,strong,Set.of(),false).equals(new Decision(strong,Reason.MANUAL)));
    check(on.compare(all,samples,task,null,Set.of(),false).equals(new Decision(cheap,Reason.LOWER_COST)));
    check(on.compare(all,samples,task,null,Set.of(cheap),false).equals(new Decision(strong,Reason.ESCALATE)));
    check(on.compare(all,samples,task,null,Set.of(cheap,strong),false).reason()==Reason.STOP);
    check(on.compare(all,samples,task,cheap,Set.of(cheap),false).reason()==Reason.STOP);
    check(on.compare(all,samples,task,null,Set.of(cheap),true).reason()==Reason.STOP);
    check(on.compare(inventory(book,catalogs).values(),samples,task,null,Set.of(),false).reason()==Reason.NO_BASELINE);
    replay(active,cheap);
    check(before.equals(book.data.toString()));
    System.out.println("Offline routing: off/manual, snapshot, modality, evidence, thresholds, cost, latency and escalation passed");
  }

  // Deliberately regress the cheaper route on unseen cases. Selection must
  // never see holdout ratings or silently substitute an unobserved result.
  static void replay(Candidate active,Candidate cheap){
    Map<String,Candidate> both=Map.of("a",active,"b",cheap);
    try{
      new RouteReplay.Cohort("edit.first-choice","a").compare(both,task);
      throw new AssertionError();
    }catch(IllegalArgumentException expected){
      check("No execution outcome".equals(expected.getMessage()));
    }
    RouteReplay.Cohort c=new RouteReplay.Cohort("edit","a");
    for(int i=0;i<10;i++)for(String key:both.keySet())
      c.add(new RouteReplay.Trial("train"+i,key,false,true,1,true,1,1,300+i,
          key.equals("a")?25:5,key+i));
    check(c.compare(both,task).reason()==Reason.LOWER_COST);
    c.add(new RouteReplay.Trial("new","a",true,true,2,true,1,1,500,25,"x"));
    check(c.paired("b").equals("no paired outcome"));
    c.add(new RouteReplay.Trial("new","b",true,false,3,false,0,.2,600,5,"-"));
    check(c.compare(both,task).candidate()==cheap);
    check(c.paired("b").contains("success=1.0->0.0 quality=1.0->0.2"));
    check(c.summary("a",c.training).evidence().p95Millis()==309);
    check(c.summary("a",c.training).low()<.8);
    for(boolean holdout:new boolean[]{true,false}){
      try{
        c.add(new RouteReplay.Trial("new","b",holdout,true,1,true,1,1,1,1,"-"));
        throw new AssertionError();
      }catch(IllegalArgumentException expected){}
    }
    c.add(new RouteReplay.Trial("extra","b",false,true,2,true,1,1,1,-1,"-"));
    c.add(new RouteReplay.Trial("extra","a",false,true,1,true,1,1,1,25,"-"));
    check(c.summary("b",c.training).unknownCosts()==1 && c.compare(both,task).reason()==Reason.KEEP);
    c.add(new RouteReplay.Trial("repeat","b",true,true,1,true,1,1,1,1,"x"));
    check(c.duplicates==1 && c.compare(both,task).reason()==Reason.STOP);
    RouteReplay.Cohort timed=new RouteReplay.Cohort("discovery","a");
    timed.add(new RouteReplay.Trial("t","a",false,false,4,true,Double.NaN,Double.NaN,360000,-1,"-"));
    var partial=timed.summary("a",timed.training);
    check(partial.wins()==0 && partial.withReceipt()==1 && !partial.evidence().toolsVerified());
    RouteReplay.Cohort incomplete=new RouteReplay.Cohort("edit","a");
    incomplete.add(new RouteReplay.Trial("n","a",false,true,1,false,1,1,1,1,"?"));
    check(!incomplete.summary("a",incomplete.training).evidence().toolsVerified());
    check(incomplete.compare(Map.of("a",active),task).reason()==Reason.STOP);
    System.out.println("Offline paired regression, missing price, unresolved and duplicate writes passed");
  }
}
