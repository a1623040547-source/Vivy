"""Run the real parking and receipt handlers with a synchronous main queue (JDK 17)."""
from pathlib import Path
import subprocess
import tempfile

src = Path('android/kernel/ChatRequests.java').read_text()
def region(start, end):
    begin = src.index(start)
    return src[begin:src.index(end, begin)]

methods = region('  private void holdBuild(', '  void saveBuild(')
methods += region('  boolean canPark()', '  String state(')
methods += region('  AgentWorker rejoin()', '    if (!c.ready) a.live.streaming')
methods += 'return c.worker; }\n'
methods += region('  boolean onScreenReady()', '  private void receive(')
methods += region('  private void deliver(', '    if (!c.revision.equals(c.transport.modelRevision()) || c.base')
methods += 'throw new AssertionError(); }'
methods = methods.replace('android.content.Intent','Object')
owns = region('    boolean owns()', '  String acceptedPlan()')
java = '''
import java.util.*;
class Probe {
  static void check(boolean pass){if(!pass)throw new AssertionError();}
  Probe a=this,space=this,tasks=this,live=this,sessions=this,builder=this,gateway=this,versions=this,task=this;
  Map<String,Call> calls=new HashMap<>();
  String thread="a",job="task",scope="project",draft="content";
  int generation=1,steps,delivered,visits;
  long id=1;
  boolean checked=true,authorized,running=true,busy=true,interrupted;
  Object cache;
  int MAX_PARKED=4;
  AgentWorker agent=new AgentWorker();
  Verification verification=new Verification(this);
  LocalBuild device=new LocalBuild(this);
  static class AgentWorker{}
  static class Verification{Verification(Probe p){}}
  class LocalBuild {
    LocalBuild(Probe p){}
    void rejoin(){ check(device==this); }
    void result(int result,Object data){
      check(thread.equals("a") && device==this && result==7);
      delivered++;
    }
  }
  static class UpgradeJournal{static String digest(String d){return d;}}
  static class Schedules{
    static Schedules INSTANCE=new Schedules();
    void resumePeers(Probe a){a.visits++;}
  }
  static class TurnStore{
    static void interrupted(Probe v,String t,Probe a){a.interrupted=true;}
  }
  void settleTransfer(){}
  void event(String kind,boolean flag){}
  void put(String k,String v){}
  void remove(String k){}
  void changed(){}
  void drop(String id){calls.remove(id);}
  void join(Probe other){}
  String optString(String k){return job;}
  int optInt(String key){return 0;}
  boolean isDestroyed(){return false;}
  String modelRevision(){return "model";}
  boolean hasCandidate(){return false;}
  String project(String t){return scope;}
  String draftDigest(){return draft;}
  class Media{boolean consumed;}
  class Call {
    Probe transport=a;
    String thread=a.thread,taskId=a.job,project,preview,draft=a.draft,revision=a.modelRevision();
    AgentWorker worker=a.agent;
    int generation=a.generation;
    long base=a.id;
    boolean cancelled,ready,building,parked;
    Runnable completion;
    Verification checks;
    Media media;
    LocalBuild local;
    Object result,profile;
    Call(Object x,String y,String z){}
''' + owns + methods + '''
  void away(){
    check(canPark()); leave(thread);
    thread="b";generation++;
    agent=new AgentWorker();
    check(!running && !busy);
  }
  void back() throws Exception { thread="a";generation++;agent=rejoin(); }
  public static void main(String[] args)throws Exception {
    for(int caseId=0;caseId<7;caseId++){
      Probe p=new Probe();
      LocalBuild device=p.device;
      Verification checks=p.verification;
      p.holdCompilation();p.away();
      check(p.device!=device && p.verification!=checks);
      if(caseId==0){
        p.back();check(p.agent!=null && p.running && p.busy);
        p.away();
      }
      p.compiled("a",device,7,null);
      p.compiled("a",device,99,null);
      check(p.buildReady("a") && p.delivered==0 && p.visits==1 && !p.onScreenReady());
      switch(caseId){
        case 1 -> p.scope="changed";
        case 2 -> p.job="changed";
        case 3 -> p.draft="changed";
        case 4 -> p.id++;
        case 5 -> {p.drop("a");p.thread="a";p.agent=new AgentWorker();p.running=p.busy=true;
          p.holdCompilation();p.compiled("a",device,99,null);check(!p.calls.get("a").ready);continue;}
      }
      p.back();
      if(caseId>0 && caseId<5){check(p.interrupted && p.delivered==0);continue;}
      check(p.device==device && checks==p.verification && p.onScreenReady());
      check(!p.onScreenReady() && p.delivered==1);
    }
    System.out.println("Park, repeated switch, ready visit, stale workspace/task/draft/base, late and duplicate receipts OK");
  }
}
'''
with tempfile.TemporaryDirectory() as folder:
    path=Path(folder)/'Probe.java'
    path.write_text(java)
    subprocess.run(['java',str(path)],check=True)
