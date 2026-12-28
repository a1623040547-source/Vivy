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
        long limit=SystemClock.elapsedRealtime()+10000;
        JSONObject data;
        do {
            Thread.sleep(300);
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
        check(send("read","automatic","true").has("text"),"authorized task continues without a site prompt");
        check(send("read").has("ask"),"automatic read never stores a grant");
        send("stop");
        job=UUID.randomUUID().toString();
        recipient=original;
        send("open","url",site+"/");
        check(observe("read").has("text"),"original profile remembered");
        send("revoke","origin",site);
        check(send("read").has("ask"),"revoke takes immediate effect");
        check(send("read","automatic","true").has("ask"),"explicit revocation overrides automatic access");
        check(send("sites").getJSONArray("sites").length()==0,"revoked site not listed");
        send("stop");
    }
    private int firstOK,firstCalls,retries,recovered,complete;
    private void observation(String host,String action,int attempt,JSONObject o,boolean ok,long start) {
        if(attempt==1){firstCalls++;if(ok)firstOK++;}
        report.append(host).append(' ').append(action).append(" attempt=").append(attempt)
            .append(" result=").append(ok?"ok":o.optString("error",o.optString("ask","incomplete")))
            .append(" http=").append(o.optInt("http")).append(" webViewCode=").append(o.optInt("webViewCode"))
            .append(" elapsedMs=").append(SystemClock.elapsedRealtime()-start).append('\n');
    }
    private boolean visit(String site,int attempt)throws Exception{
        String host=android.net.Uri.parse(site).getHost();
        long start=SystemClock.elapsedRealtime();
        JSONObject opened=attempt==1?send("open","url",site):send("navigate","url",site);
        JSONObject snapshot=opened.has("error")?opened:observe("snapshot");
        if("example.org".equals(host) && "site".equals(snapshot.optString("ask"))){
            // An earlier isolated run deliberately revoked the grant. Use only
            // a one-task consent in this disposable, synthetic example.org profile.
            snapshot=send("snapshot","allow","https://example.org","permit",snapshot.getString("permit"));
        }
        boolean ok=snapshot.has("elements");
        observation(host,"snapshot",attempt,snapshot,ok,start);
        if(!ok){
            if(attempt==1 && opened.has("tab") && snapshot.optInt("http")==0
                && Arrays.asList("dns","connect","network","network_timeout").contains(snapshot.optString("error"))){
                retries++;
                Thread.sleep(1500);
                boolean recoveredNow=visit(site,2);
                if(recoveredNow)recovered++;
                return recoveredNow;
            }
            report.append(host).append(" read skipped after failed observation\n");
            return false;
        }
        start=SystemClock.elapsedRealtime();
        JSONObject read=observe("read");
        boolean readable=read.optString("text").length()>20;
        observation(host,"read",attempt,read,readable,start);
        if("example.org".equals(host) && readable){
            check(snapshot.optString("title").equalsIgnoreCase("Example Domain") && read.optString("text").toLowerCase(Locale.ROOT).contains("documentation"),"example content");
            check(send("find","query","example").optInt("textOffset",-1)>=0,"find");
            check(send("screenshot").optBoolean("image"),"capture");
            check("stale".equals(send("click","revision","bad","ref","e1").optString("error")),"old revision");
            send("pause");
            check("paused".equals(send("read").optString("error")),"paused");
            send("resume");
            check(send("read").has("ask"),"manual content stays private");
        }
        return readable;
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
            boolean grantsReady=false;
            for(String site:new String[]{"https://example.org/","https://www.iana.org/domains/reserved","https://www.w3.org/","https://developer.android.com/","https://www.wikipedia.org/"}){
                if(visit(site,1)){complete++;if(site.equals("https://example.org/"))grantsReady=true;}
            }
            report.append("planned=10 firstCalls=").append(firstCalls).append(" firstOK=").append(firstOK)
                .append(" retries=").append(retries).append(" recoveredSites=").append(recovered)
                .append(" completeSites=").append(complete).append("/5\n");
            check(complete==5,"all public sites observable");
            check(send("tabs").optInt("count")==5,"tabs");
            send("stop");
            check(send("snapshot").has("error"),"stopped");
            if(grantsReady)testGrants();else report.append("grant checks skipped: example unavailable\n");
            if("true".equals(args.getString("loopback"))){
                job=UUID.randomUUID().toString();
                send("open","url","https://127.0.0.1:39888/");
                JSONObject down=observe("snapshot");
                check("connect".equals(down.optString("error")) && down.optInt("webViewCode")!=0,"closed port "+down.optString("error")+":"+down.optInt("webViewCode"));
                send("navigate","url","https://127.0.0.1:38491/");
                JSONObject failed=observe("snapshot");
                check("tls".equals(failed.optString("error")),"untrusted certificate "+failed.optString("error"));
                if(grantsReady){
                    send("navigate","url","https://example.org/");
                    check(observe("snapshot").has("ask"),"error cleared on fresh navigation");
                }
                send("stop");
            }
            send("clear");
            app.unbindService(this);
        }catch(Throwable ex){report.append("FAIL ").append(ex.getClass().getSimpleName());}
        result.putString("checks",report.toString());
        finish(report.indexOf("FAIL")<0?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
    }
}
