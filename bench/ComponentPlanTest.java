package app.vivy.android;
import static app.vivy.android.ComponentPlan.Step.*;
public final class ComponentPlanTest implements ComponentPlan.SystemState {
  boolean present, permission, current=true;
  public boolean installed(){return present;}
  public boolean permission(){return permission;}
  public boolean current(){return current;}
  private static void check(boolean ok){if(!ok) throw new AssertionError();}
  public static void main(String[] args) throws Exception {
    ComponentPlanTest device=new ComponentPlanTest();
    ComponentPlan first=new ComponentPlan(device);
    check(first.begin()==PERMISSION && first.begin()==STOP);
    check(first.returned(INSTALL,false)==STOP);
    check(first.returned(PERMISSION,false)==STOP);
    device.permission=true;
    ComponentPlan cancel=new ComponentPlan(device);
    check(cancel.begin()==INSTALL && cancel.returned(INSTALL,true)==STOP);
    ComponentPlan missing=new ComponentPlan(device);
    check(missing.begin()==INSTALL && missing.returned(INSTALL,false)==STOP);
    ComponentPlan install=new ComponentPlan(device);
    check(install.begin()==INSTALL);
    device.present=true;
    check(cancel.returned(INSTALL,false)==STOP);
    check(install.returned(INSTALL,false)==READY && install.returned(INSTALL,false)==STOP);
    device.permission=false;
    check(new ComponentPlan(device).begin()==READY);
    device.current=false;
    check(new ComponentPlan(device).begin()==STOP);
    device.current=true; device.present=false;
    ComponentPlan approved=new ComponentPlan(device);
    check(approved.begin()==PERMISSION);
    device.permission=true;
    check(approved.returned(PERMISSION,false)==INSTALL);
    device.current=false;
    check(approved.returned(INSTALL,false)==STOP);
  }
}
