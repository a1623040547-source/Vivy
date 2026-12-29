package app.vivy.android;

import java.nio.file.*;
import java.util.*;
import org.json.*;
import static app.vivy.android.RouteEvaluation.*;

/**
 * Replay local, reduced selection records. Each input cohort uses one harness,
 * task, rubric and cost unit. Never ingest prompts, model responses or secrets.
 */
public final class RouteReplay {
  // A case is one independent trial per candidate. Repeated reads count as
  // calls, not successes. Writes are committed operation IDs, not attempts.
  record Trial(String id,String candidate,boolean holdout,boolean passed,int calls,
               boolean toolReceipt,double adherence,double quality,long ms,long cost,
               String writes) {}

  static final class Cohort {
    final String task,base;
    final Map<String,String> input=new HashMap<>();
    final Map<String,Map<String,Trial>> runs=new TreeMap<>();
    final Set<String> training=new TreeSet<>(),holdout=new TreeSet<>(),effects=new HashSet<>();
    int duplicates,unresolved;
    Cohort(String task,String base){this.task=task;this.base=base;}

    void add(Trial t){
      Set<String> other=t.holdout?training:holdout;
      if(other.contains(t.id) || t.calls<0 || t.toolReceipt && t.calls==0 ||
          !score(t.quality) || !score(t.adherence) || t.ms==0 || t.ms< -1 || t.cost< -1 ||
          runs.computeIfAbsent(t.candidate,k->new HashMap<>()).putIfAbsent(t.id,t)!=null)
        throw new IllegalArgumentException("Invalid, duplicate or leaked trial");
      (t.holdout?holdout:training).add(t.id);
      if(t.writes.equals("?"))unresolved++;
      else if(!t.writes.equals("-"))
        for(String id:t.writes.split(",",-1))if(!effects.add(token(id)))duplicates++;
    }

    // Compare only common training cases. Missing observations never become
    // successful outcomes or zero-priced calls. The holdout remains untouched.
    boolean selectionOnly(){return task.endsWith(".first-choice");}

    Decision compare(Map<String,Candidate> inventory,Criteria limits){
      if(selectionOnly())throw new IllegalArgumentException("No execution outcome");
      if(!inventory.keySet().equals(runs.keySet()) || !inventory.containsKey(base) || !inventory.get(base).current ||
          !limits.task().equals(task))throw new IllegalArgumentException("Inventory mismatch");
      Map<Candidate,Evidence> evidence=new HashMap<>();
      runs.forEach((key,rows)->{
        if(!training.isEmpty() && rows.keySet().containsAll(training))
          evidence.put(inventory.get(key),summary(key,training).evidence);
      });
      return new RouteEvaluation(true).compare(inventory.values(),evidence,limits,null,Set.of(),
          duplicates>0 || unresolved>0);
    }

    Summary summary(String candidate,Set<String> cases){
      Map<String,Trial> rows=runs.get(candidate);
      int n=cases.size(),wins=0,calls=0,withReceipt=0,unknown=0;
      double quality=0,adherence=0;
      boolean receipt=true,incomplete=false;
      long cost=0;
      long[] times=new long[n];
      int i=0;
      if(n==0)throw new IllegalArgumentException("No cases");
      for(String id:cases){
        Trial t=Objects.requireNonNull(rows.get(id));
        if(t.passed)wins++;
        calls+=t.calls;
        if(t.toolReceipt)withReceipt++;
        if(t.passed && !t.toolReceipt)receipt=false;
        quality+=t.quality;adherence+=t.adherence;
        if(t.cost<0)unknown++;else cost=Math.addExact(cost,t.cost);
        if(t.ms<0)incomplete=true;
        times[i++]=t.ms;
      }
      Arrays.sort(times);
      long p95=incomplete?-1:times[(int)Math.ceil(n*.95)-1];
      long mean=unknown!=0?-1:cost/n+(cost%n==0?0:1);
      double rate=(double)wins/n,z=1.96,z2=z*z;
      double center=(rate+z2/(2*n))/(1+z2/n);
      double width=z*Math.sqrt((rate*(1-rate)+z2/(4*n))/n)/(1+z2/n);
      return new Summary(new Evidence(task,n,adherence/n,quality/n,rate,p95,mean,wins>0 && receipt),
          wins,calls,withReceipt,unknown,Math.max(0,center-width),Math.min(1,center+width));
    }

    String paired(String selected){
      if(selected==null || holdout.isEmpty() || !runs.get(base).keySet().containsAll(holdout)
          || !runs.get(selected).keySet().containsAll(holdout))return "no paired outcome";
      Evidence a=summary(base,holdout).evidence,b=summary(selected,holdout).evidence;
      return "paired="+holdout.size()+" success="+a.success()+"->"+b.success()
          +" quality="+value(a.quality())+"->"+value(b.quality())
          +" adherence="+value(a.adherence())+"->"+value(b.adherence())
          +" meanCostMicros="+value(a.costMicros())+"->"+value(b.costMicros())
          +" p95ms="+value(a.p95Millis())+"->"+value(b.p95Millis());
    }
  }
  record Summary(Evidence evidence,int wins,int calls,int withReceipt,int unknownCosts,double low,double high){}

  private static boolean score(double x){return Double.isNaN(x)|| x>=0 && x<=1;}
  private static String value(double x){return x>=0?Double.toString(x):"unknown";}
  private static String token(String s){
    if(!s.matches("[A-Za-z0-9_.-]{1,64}"))throw new IllegalArgumentException("Expected alias");
    return s;
  }
  private static double grade(String s){return s.equals("?")?Double.NaN:Double.parseDouble(s);}
  private static long count(String s){return s.equals("?")?-1:Long.parseLong(s);}
  private static boolean flag(String s){
    return switch(s){case "1"->true;case "0"->false;default->throw new IllegalArgumentException();};
  }

  static Map<String,Cohort> read(Path file)throws Exception{
    Map<String,Cohort> groups=new TreeMap<>();
    for(String line:Files.readAllLines(file)){
      if(line.isBlank() || line.startsWith("#"))continue;
      String[] v=line.split("\\s+");
      if(v.length!=14)throw new IllegalArgumentException("Unexpected columns");
      Cohort c=groups.computeIfAbsent(token(v[0]),task->new Cohort(task,token(v[1])));
      if(!v[1].equals(c.base))throw new IllegalArgumentException("Baseline changed");
      c.add(new Trial(token(v[2]),token(v[3]),flag(v[4]),flag(v[5]),Integer.parseInt(v[6]),
          flag(v[7]),grade(v[8]),grade(v[9]),count(v[10]),count(v[11]),v[12]));
      if(!v[13].equals("text") && !v[13].equals("?"))throw new IllegalArgumentException();
      String prev=c.input.putIfAbsent(v[3],v[13]);
      if(prev!=null && !prev.equals(v[13]))throw new IllegalArgumentException("Capability changed");
    }
    return groups;
  }

  // Ephemeral inventory aliases; no connection or provider access.
  static Map<String,Candidate> snapshot(Cohort c)throws Exception{
    ConnectionBook book=new ConnectionBook(null);
    Map<String,JSONArray> catalogs=new HashMap<>();
    Map<String,String> ids=new TreeMap<>();
    List<String> names=new ArrayList<>(c.runs.keySet());
    if(!names.remove(c.base))throw new IllegalArgumentException("Missing baseline");
    names.add(c.base);
    for(String name:names){
      book.update(new JSONObject().put("model",name).put("token","fixture")
          .put("url","https://offline.invalid/v1/responses"),true,null);
      ids.put(name,book.active());
      if("text".equals(c.input.get(name)))
        catalogs.put(book.active(),new JSONArray().put(new JSONObject().put("id",name)
            .put("input_modalities",new JSONArray().put("text"))));
    }
    Map<String,Candidate> snapshot=RouteEvaluation.inventory(book,catalogs),byName=new TreeMap<>();
    for(String name:names){
      byName.put(name,snapshot.get(ids.get(name)));
    }
    return Map.copyOf(byName);
  }

  static Criteria criteria(String task){
    return new Criteria(task,Set.of("text"),true,10,.9,.8,.9,5000,50);
  }

  public static void main(String[] args)throws Exception{
    for(Cohort c:read(Path.of(args[0])).values()){
      if(c.selectionOnly()){
        // A pre-dispatch rejection says nothing about downstream execution.
        for(var entry:c.runs.entrySet()){
          int eligible=0;
          for(Trial t:entry.getValue().values()){
            if(t.calls!=0 || t.toolReceipt || !t.writes.equals("-") || t.holdout)
              throw new IllegalArgumentException("Not a selection-only record");
            if(t.passed)eligible++;
          }
          System.out.printf(Locale.ROOT,"%s %s eligible=%d/%d dispatched=0 outcome=unknown excluded%n",
              c.task,entry.getKey(),eligible,entry.getValue().size());
        }
        continue;
      }
      Map<String,Candidate> byName=snapshot(c);
      Set<String> names=c.runs.keySet();
      for(String name:names){
        Set<String> train=new TreeSet<>(c.training);train.retainAll(c.runs.get(name).keySet());
        if(train.isEmpty())continue;
        Summary s=c.summary(name,train);
        System.out.printf(Locale.ROOT,"%s %s success=%d/%d Wilson95=[%.3f,%.3f] calls=%d tasksWithToolReceipt=%d unknownCost=%d quality=%s%n",
            c.task,name,s.wins,train.size(),s.low,s.high,s.calls,s.withReceipt,s.unknownCosts,value(s.evidence.quality()));
      }
      Decision d=c.compare(byName,criteria(c.task));
      String selected=null;
      for(String name:names)if(byName.get(name)==d.candidate())selected=name;
      System.out.println("offline="+d.reason()+" selected="+selected+" duplicates="+c.duplicates+" uncertain="+c.unresolved+
          " "+c.paired(selected));
    }
  }
}
