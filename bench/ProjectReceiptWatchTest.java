package app.vivy.android;

import java.util.*;
import java.util.function.Consumer;

final class ProjectReceiptWatchTest {
  final Queue<Runnable> queue=new ArrayDeque<>();
  final List<String> results=new ArrayList<>();
  Boolean present=true;
  int owner=1;
  ProjectReceiptWatch start(int id){
    ProjectReceiptWatch watch=new ProjectReceiptWatch((r,ms)->queue.add(r),
        cb->queue.add(()->cb.accept(present)),()->owner==id,
        state->{results.add(state);owner=0;});
    watch.check();
    return watch;
  }
  void run(int n){while(n-->0)queue.remove().run();}
  void test(){
    ProjectReceiptWatch a=start(1);
    run(2);present=false;run(2);present=null;run(2);
    present=false;run(2);present=true;run(2);
    assert owner==1 && results.isEmpty();
    present=false;run(4);
    assert owner==0 && results.equals(List.of("unconfirmed"));
    owner=2;a.finished(true);
    ProjectReceiptWatch b=start(2);
    run(2); b.finished(true);run(2);
    assert owner==0 && results.equals(List.of("unconfirmed","installed"));
    owner=3;ProjectReceiptWatch c=start(3);
    c.finished(false);owner=0;run(2);
    assert results.size()==2 && queue.isEmpty();
    System.out.println("PASS transient loss, unavailable query, missing broadcast, next owner, late result, primary wins");
  }
  public static void main(String[] args){new ProjectReceiptWatchTest().test();}
}
