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
      cwd=new CheckoutDirectory(root,"");
      for(String asset:new String[]{"fixture.mp4","short.mp4"})try(java.io.InputStream in=getTargetContext().getAssets().open(asset)){
        java.nio.file.Files.copy(in,new File(root,asset).toPath());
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
  private static CheckoutDirectory cwd;
  static JSONObject invoke(String op,String path,String extra,String expected)throws Exception {
    JSONObject input=new JSONObject(extra).put("path",path);
    JSONObject reply=AndroidMedia.run(op,input,cwd,new File(root,"imports"),new File(root,"media"),()->true);
    android.util.Log.i("VideoProbe",op+" "+reply);
    if(!expected.equals(reply.optString("reason",reply.getString("status"))))throw new AssertionError(expected);
    return reply;
  }
  static void verifyTrack(String path, AudioContainer expected) throws Exception {
    android.media.MediaMetadataRetriever reader = new android.media.MediaMetadataRetriever();
    try (java.io.FileInputStream input = new java.io.FileInputStream(path)) {
      reader.setDataSource(input.getFD());
      String mime = reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
      boolean audio = "yes".equals(reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
      boolean video = "yes".equals(reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO));
      if (AudioContainer.identify(mime,audio,video) != expected) throw new AssertionError(mime);
    } finally { reader.release(); }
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
    File project=new File(root,"project"), nested=new File(project,"child");
    if(!nested.mkdirs())throw new AssertionError();
    CheckoutDirectory original=cwd;
    cwd=new CheckoutDirectory(project,"child");
    if(!nested.renameTo(new File(project,"retained")))throw new AssertionError();
    android.system.Os.symlink(root.getPath(),nested.getPath());
    invoke("probe",f,"{}","checkout_changed");
    java.nio.file.Files.delete(nested.toPath());
    if(!nested.mkdir())throw new AssertionError();
    invoke("probe",f,"{}","checkout_changed");
    cwd=original;
    JSONObject shortVideo=invoke("probe","short.mp4","{}","ok");
    if(shortVideo.getLong("videoDurationMs")!=1000 || shortVideo.getLong("audioDurationMs")<2900)
      throw new AssertionError("duration per track");
    invoke("frame","short.mp4","{atMs:2000}","invalid_time");
    invoke("sheet","short.mp4","{timesMs:[100,2000]}","invalid_time");
    invoke("clip","short.mp4","{startMs:2000,endMs:2400}","invalid_range");
    invoke("audio","short.mp4","{startMs:2000,endMs:2400}","ok");
    JSONObject clip=invoke("clip",f,"{startMs:1250,endMs:2300}","ok");
    if(clip.getLong("firstSampleUs")!=1000000 || clip.getInt("audioSamples")==0)throw new AssertionError();
    invoke("probe",clip.getString("path"),"{}","ok");
    JSONObject audio=invoke("audio",f,"{startMs:100,endMs:800}","ok");
    if(invoke("probe",audio.getString("path"),"{}","ok").has("video"))throw new AssertionError();
    verifyTrack(new File(root,f).getPath(),null);
    verifyTrack(audio.getString("path"), AudioContainer.M4A);
    invoke("frame",audio.getString("path"),"{}","no_video");
    JSONObject wav=invoke("audio",audio.getString("path"),"{format:wav,startMs:125,endMs:525}","ok");
    verifyTrack(wav.getString("path"), AudioContainer.WAV);
    JSONObject decoded=invoke("probe",wav.getString("path"),"{}","ok");
    if(Math.abs(decoded.getLong("durationMs")-400)>2 || !"audio/raw".equals(decoded.getString("audio")))
      throw new AssertionError(decoded);
    invoke("audio",f,"{format:bad}","unsupported_format");
    JSONObject cancelled=AndroidMedia.run("probe",new JSONObject(),cwd,root,root,()->false);
    if(!"cancelled".equals(cancelled.getString("status")))throw new AssertionError();
    File[] unfinished=new File(root,"media/video").listFiles((dir,name)->name.endsWith(".part"));
    if(unfinished==null || unfinished.length!=0)throw new AssertionError("unfinished outputs");
  }
}
