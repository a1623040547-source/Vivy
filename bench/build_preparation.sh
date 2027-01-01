#!/bin/bash
# JVM adapter test. No OS permission, installer or SDK download.
set -eu
d=$(mktemp -d)
cat > "$d/ComponentCache.java" <<'JAVA'
package app.vivy.components;
public class ComponentCache { public enum Role { BUILDER } }
JAVA
cat > "$d/SetupTest.java" <<'JAVA'
package app.vivy.android;
import org.json.*;
import java.util.function.*;
import app.vivy.components.ComponentCache.Role;
class R { static class string {
  static int vi_setup_changed=1,vi_setup_return=2,vi_setup_held=3,vi_setup_builder=4,
    vi_setup_cancelled=5,vi_setup_terms=6,vi_setup_download=7;
}}
class LocalBuild {
  enum Status { NEEDS_PLATFORM, NEEDS_BUILDER, READY, STORAGE;
    String describe(boolean zh){return name();}
  }
  static boolean canCompile(Status s){return s==Status.READY;}
}
class Main {
  JSONObject task=new JSONObject(), draft=new JSONObject();
  Main versions=this, builder=this, outcomes=this;
  long id=42; int generation=8; String thread="local";
  boolean running=true,visible=true;
  LocalBuild.Status local=LocalBuild.Status.NEEDS_BUILDER;
  boolean chinese(){return false;}
  Main deviceWindow(){return visible?this:null;}
  boolean isDestroyed(){return false;}
  String getString(int i){return "reason"+i;}
  Main capabilities(){return this;}
}
class ComponentInstaller {
  static int calls;
  static Consumer<Boolean> done;
  static void request(Main a,Role role,BooleanSupplier current,Consumer<Boolean> callback){
    assert current.getAsBoolean() && role==Role.BUILDER;
    calls++;done=callback;
  }
}
class PlatformReview {
  enum Result { READY, CANCELLED, TERMS, DOWNLOAD, UNAVAILABLE }
  static int calls;
  static Consumer<Result> done;
  static void request(Main a,BooleanSupplier current,Consumer<Result> callback){
    assert current.getAsBoolean();calls++;done=callback;
  }
}
class SetupTest {
  public static void main(String[] args)throws Exception {
    for(String mode:"ready late-hold install-denied held cancelled sdk-error stale changed hidden stalled stopped".split(" ")){
      Main a=new Main();
      a.task.put("taskId","alpha").put("installExcluded",mode.equals("held"));
      JSONObject draft=a.draft.put("sample.txt","unsaved"), task=a.task;
      int[] events={0,0};
      ComponentInstaller.calls=PlatformReview.calls=0;
      boolean waiting=BuildPreparation.request(a,a.local,()->{
        assert a.task==task && a.draft==draft && a.id==42 && a.thread.equals("local");
        events[0]++;
      },error->{assert !error.isEmpty();events[1]++;});
      assert waiting && ComponentInstaller.calls==(mode.equals("held")?0:1);
      if(!mode.equals("held")){
        if(mode.equals("late-hold"))task.put("installExcluded",true);
        if(mode.equals("stale"))a.thread="other";
        if(mode.equals("stopped"))task.put("userStopped",true);
        if(mode.equals("changed"))a.draft=new JSONObject();
        if(mode.equals("hidden"))a.visible=false;
        if(!mode.equals("stalled"))a.local=LocalBuild.Status.NEEDS_PLATFORM;
        ComponentInstaller.done.accept(!mode.equals("install-denied"));
        ComponentInstaller.done.accept(true);
      }
      boolean sdk=mode.matches("ready|cancelled|sdk-error");
      assert PlatformReview.calls==(sdk?1:0):mode;
      if(sdk){
        a.local=LocalBuild.Status.READY;
        PlatformReview.done.accept(mode.equals("ready")?PlatformReview.Result.READY:
            mode.equals("cancelled")?PlatformReview.Result.CANCELLED:PlatformReview.Result.DOWNLOAD);
        PlatformReview.done.accept(PlatformReview.Result.READY);
      }
      assert events[0]==(mode.equals("ready")?1:0):mode;
      assert events[1]==(mode.matches("ready|stale|stopped")?0:1):mode;
      assert draft.getString("sample.txt").equals("unsaved");
      System.out.println(mode+" resume="+events[0]+" pause="+events[1]);
    }
  }
}
JAVA
javac -cp "$1" -d "$d" "$d"/*.java android/kernel/InstallScope.java android/compiler/{BuildPreparation,ComponentPlan}.java bench/ComponentPlanTest.java
java -ea -cp "$d:$1" app.vivy.android.SetupTest
java -ea -cp "$d:$1" app.vivy.android.ComponentPlanTest
