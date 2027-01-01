package app.vivy.android;

import java.io.*;
import java.net.HttpURLConnection;
import org.json.*;

public final class ProjectionTest {
  static void check(boolean ok) { if(!ok)throw new AssertionError(); }
  static class Probe extends HttpURLConnection {
    final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
    final String mode;
    boolean current=true;
    int connections;
    Probe(String mode){super(null);this.mode=mode;}
    public void connect(){}
    public void disconnect(){}
    public boolean usingProxy(){return false;}
    public OutputStream getOutputStream(){
      connections++;
      if("connect".equals(mode))current=false;
      return bytes;
    }
  }

  public static void main(String[] args)throws Exception {
    for(String mode:new String[]{"queued","connect","journal","sent","uncertain","cancelled","broken"}) {
      Probe probe=new Probe(mode);
      Gateway gateway=new Gateway();
      JSONObject task=new JSONObject().put("input",new JSONArray().put("retain"));
      RequestProjection once=new RequestProjection(()->{
        if(mode.equals("broken"))throw new IllegalStateException();
        return probe.current;
      },a->a.put("private-marker"));
      if(mode.equals("queued"))probe.current=false;
      gateway.modelWrite=()->{
        if(mode.equals("journal"))probe.current=false;
        if(mode.equals("cancelled"))gateway.cancelled=true;
      };
      try {
        RequestProjection.dispatch(once,p->{
          gateway.post(gateway.copy(task,p),p,probe);
          probe.current=false;
          if(mode.equals("uncertain"))throw new IOException("after write");
          return new byte[0];
        });
        check(!mode.equals("uncertain")&&!mode.equals("cancelled"));
      } catch(InterruptedIOException cancelled){check(mode.equals("cancelled"));}
        catch(IOException failed){check(mode.equals("uncertain"));}
      boolean sent=mode.equals("sent")||mode.equals("uncertain");
      check(!task.toString().contains("private-marker"));
      check(probe.connections==((mode.equals("connect")||mode.equals("journal"))?2:1));
      check(gateway.pendingPost!=mode.equals("cancelled"));
      if(mode.equals("cancelled"))check(probe.bytes.size()==0);
      else {
        JSONArray input=new JSONObject(probe.bytes.toString("UTF-8")).getJSONArray("input");
        check(input.length()==(sent?2:1)&&input.getString(0).equals("retain"));
        if(sent)check(input.getString(1).equals("private-marker"));
      }
    }
    System.out.println("PASS queued, connection, journal, sent, uncertain, cancel and failed consent");
  }
}
