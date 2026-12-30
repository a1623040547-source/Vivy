package app.vivy.android;
import static app.vivy.android.WidgetRoute.*;
final class WidgetCheck {
    public static void main(String[] args) {
        Target a=new Target(7,"one","job1",3,fresh()), b=new Target(17,"two","job2",11,fresh());
        assert !identity(7).equals(identity(17));
        for(int n=0;n<2;n++)assert resolve(a,true,ACTION,identity(7),a.ticket())==a;
        assert resolve(b,true,ACTION,identity(17),b.ticket()).anchor().equals("11/activity");
        assert resolve(null,true,ACTION,identity(7),a.ticket())==null;
        assert resolve(a,false,ACTION,identity(7),a.ticket())==null;
        assert resolve(a,true,ACTION,identity(17),a.ticket())==null;
        assert resolve(a,true,ACTION,identity(7),b.ticket())==null;
        assert resolve(a,true,ACTION,identity(7),null)==null;
        assert resolve(a,true,"app.vivy.android.SHOW_OUTCOME",identity(7),a.ticket())==null;
        Target replacement=new Target(7,"two","job2",11,fresh());
        assert resolve(replacement,true,ACTION,identity(7),a.ticket())==null;
        assert resolve(replacement,true,ACTION,identity(7),replacement.ticket())==replacement;
        assert resolve(a,true,ACTION,identity(7)+"/more",a.ticket())==null;
        System.out.println("PASS route identity, repeat taps, wrong IDs/tickets/actions, rebind, deleted and unplaced");
    }
}
