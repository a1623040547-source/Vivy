package local.qa.vivy.web;

import android.app.*;
import android.content.*;
import android.os.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/** Runs against a signed candidate in a disposable profile. No cookies, content or URLs logged. */
public final class Replay extends Instrumentation implements ServiceConnection {
    private final BlockingQueue<Messenger> connections=new LinkedBlockingQueue<>();
    private Messenger service;
    private String recipient=UUID.randomUUID().toString();
    private String job=UUID.randomUUID().toString();
    private Bundle args;
    private final StringBuilder report=new StringBuilder();
    public void onCreate(Bundle b){args=b;start();}
    public void onServiceConnected(ComponentName n,IBinder binder){connections.add(new Messenger(binder));}
    public void onServiceDisconnected(ComponentName n){}
    private JSONObject send(String action,String... fields)throws Exception {
        JSONObject req=new JSONObject().put("action",action).put("job",job).put("recipient",recipient);
        for(int i=0;i<fields.length;i+=2)req.put(fields[i],fields[i+1]);
        BlockingQueue<Bundle> responses=new LinkedBlockingQueue<>();
        ResultReceiver response=new ResultReceiver(null){
            protected void onReceiveResult(int code,Bundle data){responses.add(data);}
        };
        Parcel parcel=Parcel.obtain();
        response.writeToParcel(parcel,0);parcel.setDataPosition(0);
        Message message=Message.obtain();
        message.getData().putParcelable("reply",ResultReceiver.CREATOR.createFromParcel(parcel));
        parcel.recycle();
        message.getData().putString("request",req.toString());
        service.send(message);
        Bundle bundle=responses.poll(16,TimeUnit.SECONDS);
        if(bundle==null)throw new AssertionError("timeout "+action);
        JSONObject result=new JSONObject(bundle.getString("data"));
        if(bundle.containsKey("frame"))result.put("image",true);
        return result;
    }
    private JSONObject observe(String action)throws Exception{
        long limit=SystemClock.elapsedRealtime()+15000;
        JSONObject data;
        do {
            Thread.sleep(200);
            data=send(action);
        }while(data.optString("error").equals("loading") && SystemClock.elapsedRealtime()<limit);
        return data;
    }
    private void check(boolean ok,String key){
        report.append(key).append(ok?" OK\n":" FAIL\n");
    }
    private void testGrants()throws Exception{
        final String site="https://example.org";
        final String original=recipient;
        job=UUID.randomUUID().toString();
        send("open","url",site+"/");
        JSONObject ask=observe("read");
        check("site".equals(ask.optString("ask")),"handoff makes site private");
        JSONObject grant=send("read","allow",site,"permit",ask.getString("permit"),"remember","true");
        check(grant.has("text"),"allow one profile");
        recipient=UUID.randomUUID().toString();
        check("stale".equals(send("read").optString("error")),"changed recipient rejects same tab");
        send("stop");
        job=UUID.randomUUID().toString();
        send("open","url",site+"/");
        check(observe("read").has("ask"),"another profile cannot inherit");
        send("stop");
        job=UUID.randomUUID().toString();
        recipient=original;
        send("open","url",site+"/");
        check(observe("read").has("text"),"original profile remembered");
        send("revoke","origin",site);
        check(send("read").has("ask"),"revoke takes immediate effect");
        check(send("sites").getJSONArray("sites").length()==0,"revoked site not listed");
        send("stop");
    }
    public void onStart(){
        Context app=getTargetContext();
        Bundle result=new Bundle();
        try {
            Intent bind=new Intent().setClassName(app,"app.vivy.android.WebAgentService");
            if(!app.bindService(bind,this,Context.BIND_AUTO_CREATE))throw new AssertionError("bind");
            service=connections.poll(10,TimeUnit.SECONDS);
            if(!"true".equals(args.getString("isolated")))throw new AssertionError("isolated disposable AVD required");
            send("clear");
            check(send("open","url","http://example.org/").has("error"),"https-only");
            check(send("open","url","https://user@example.org/").has("error"),"reject-userinfo");
            for(String site:new String[]{"https://example.org/","https://www.iana.org/domains/reserved","https://www.w3.org/","https://developer.android.com/","https://www.wikipedia.org/"}){
                String host=android.net.Uri.parse(site).getHost();
                send("open","url",site);
                JSONObject snapshot=observe("snapshot");
                check(snapshot.has("elements"),host+" snapshot "+snapshot.optString("error")+snapshot.optString("ask"));
                JSONObject read=observe("read");
                check(read.optString("text").length()>20,host+" read "+read.optString("error")+read.optString("ask"));
                if(site.contains("example.org")){
                    check(snapshot.optString("title").equalsIgnoreCase("Example Domain") && read.optString("text").toLowerCase(Locale.ROOT).contains("documentation"),"example content");
                    check(send("find","query","example").optInt("textOffset",-1)>=0,"find");
                    check(send("screenshot").optBoolean("image"),"capture");
                    check("stale".equals(send("click","revision","bad","ref","e1").optString("error")),"old revision");
                    send("pause");
                    check("paused".equals(send("read").optString("error")),"paused");
                    send("resume");
                    check(send("read").has("ask"),"manual content stays private");
                }
            }
            check(send("tabs").optInt("count")==5,"tabs");
            send("stop");
            check(send("snapshot").has("error"),"stopped");
            testGrants();
            send("clear");
            app.unbindService(this);
        }catch(Throwable ex){report.append("FAIL ").append(ex.getClass().getSimpleName());}
        result.putString("checks",report.toString());
        finish(report.indexOf("FAIL")<0?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
    }
}
