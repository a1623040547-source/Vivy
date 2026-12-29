package app.vivy.android;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import java.io.File;
import org.json.*;

public final class AndroidMediaProbe extends android.app.Instrumentation {
  @Override public void onCreate(android.os.Bundle args){start();}
  @Override public void onStart(){
    android.os.Bundle report=new android.os.Bundle();
    try{
      root=getTargetContext().getFilesDir().getCanonicalFile();
      try(java.io.InputStream in=getTargetContext().getAssets().open("fixture.mp4")){
        java.nio.file.Files.copy(in,new File(root,"fixture.mp4").toPath());
      }
      java.nio.file.Files.write(new File(root,"bad.mp4").toPath(),new byte[]{1,2});
      android.system.Os.symlink("/dev/null",new File(root,"outside-link").getPath());
      exercise();
      report.putString("stream","PASS synthetic media");
      finish(-1,report);
    }catch(Throwable t){
      report.putString("stream",android.util.Log.getStackTraceString(t));
      finish(0,report);
    }
  }
  private static File root;
  static JSONObject invoke(String op,String path,String extra,String expected)throws Exception {
    JSONObject input=new JSONObject(extra).put("path",path);
    JSONObject reply=AndroidMedia.run(op,input,root,new File(root,"imports"),new File(root,"media"),()->true);
    android.util.Log.i("VideoProbe",op+" "+reply);
    if(!expected.equals(reply.optString("reason",reply.getString("status"))))throw new AssertionError(expected);
    return reply;
  }
  static void exercise() throws Exception {
    String f="fixture.mp4";
    JSONObject probe=invoke("probe",f,"{}","ok");
    if(!probe.has("audio") || !probe.has("video"))throw new AssertionError();
    invoke("frame",f,"{atMs:1300,width:160}","ok");
    JSONObject sheet=invoke("sheet",f,"{timesMs:[200,400,1200,1400,2200],minChange:0.15}","ok");
    if(sheet.getJSONArray("samples").length()!=3)throw new AssertionError();
    Bitmap image=BitmapFactory.decodeFile(sheet.getString("path"));
    int r=image.getPixel(160,90), b=image.getPixel(480,90), g=image.getPixel(800,90);
    image.recycle();
    if(Color.red(r)<220 || Color.blue(b)<220 || Color.green(g)<100)throw new AssertionError("sample colors");
    invoke("sheet",f,"{count:25}","sample_count");
    invoke("frame",f,"{atMs:5000}","invalid_time");
    invoke("probe","../outside.mp4","{}","outside_workspace");
    invoke("probe","outside-link","{}","outside_workspace");
    invoke("probe","bad.mp4","{}","unsupported_or_damaged");
    JSONObject clip=invoke("clip",f,"{startMs:1250,endMs:2300}","ok");
    if(clip.getLong("firstSampleUs")!=1000000 || clip.getInt("audioSamples")==0)throw new AssertionError();
    invoke("probe",clip.getString("path"),"{}","ok");
    JSONObject audio=invoke("audio",f,"{startMs:100,endMs:800}","ok");
    if(invoke("probe",audio.getString("path"),"{}","ok").has("video"))throw new AssertionError();
    invoke("frame",audio.getString("path"),"{}","no_video");
    JSONObject cancelled=AndroidMedia.run("probe",new JSONObject(),root,root,root,()->false);
    if(!"cancelled".equals(cancelled.getString("status")))throw new AssertionError();
    File[] unfinished=new File(root,"media/video").listFiles((dir,name)->name.endsWith(".part"));
    if(unfinished==null || unfinished.length!=0)throw new AssertionError("unfinished outputs");
  }
}
