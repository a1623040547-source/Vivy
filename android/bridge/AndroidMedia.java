package app.vivy.android;

import android.graphics.*;
import android.media.*;
import android.os.SystemClock;
import android.system.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;
import org.json.*;

/** A bounded local operation. Never accepts a network URL or a caller-chosen destination. */
final class AndroidMedia {
  private static final long MIB=1L<<20;
  private static final Semaphore decoder=new Semaphore(1);
  private final long deadline=SystemClock.elapsedRealtime()+30000;
  private final BooleanSupplier active;
  private AndroidMedia(BooleanSupplier active){this.active=active;}

  private static final class Failure extends IOException {
    Failure(String reason){super(reason);}
  }
  private static void check(boolean ok,String reason) throws Failure {
    if(!ok)throw new Failure(reason);
  }
  private void poll() throws Failure {
    check(active.getAsBoolean() && !Thread.currentThread().isInterrupted(),"cancelled");
    check(SystemClock.elapsedRealtime()<deadline,"timeout");
  }
  static JSONObject run(String op,JSONObject args,CheckoutDirectory cwd,File imports,File media,BooleanSupplier active) throws JSONException {
    if(!decoder.tryAcquire())return new JSONObject().put("status","busy");
    try {
      return new AndroidMedia(active).process(op,args,cwd,imports,media);
    }catch(Exception e){
      String reason=e instanceof Failure?e.getMessage():e instanceof JSONException?"invalid_input":"unsupported_or_damaged";
      return new JSONObject().put("status","cancelled".equals(reason)?"cancelled":"error").put("reason",reason);
    }finally{decoder.release();}
  }

  private JSONObject process(String op,JSONObject a,CheckoutDirectory cwd,File imports,File media) throws Exception {
    poll();
    String raw=a.getString("path");
    check(!raw.isBlank() && raw.length()<4096 && !raw.contains("://"),"invalid_path");
    File f=new File(raw);
    if(!f.isAbsolute()){
      check(cwd!=null,"no_checkout");
      f=new File(cwd.path,raw);
    }
    check(cwd==null || cwd.unchanged(),"checkout_changed");
    f=f.getCanonicalFile();
    File output=new File(media,"video");
    check(output.equals(output.getCanonicalFile()),"invalid_workspace");
    boolean attached=imports.equals(f.getParentFile()) && f.getName().matches("[a-f0-9]{64}");
    boolean local=cwd!=null && f.toPath().startsWith(cwd.path.toPath())
        && !Arrays.asList(f.getPath().split("/")).contains(".git");
    check(attached || local || output.equals(f.getParentFile()),"outside_workspace");
    check(f.isFile() && f.length()>0,"missing_file");
    FileDescriptor fd=Os.open(f.getPath(),OsConstants.O_RDONLY|OsConstants.O_NOFOLLOW|OsConstants.O_NONBLOCK,0);
    try{
      StructStat opened=Os.fstat(fd), named=Os.lstat(f.getPath());
      check(OsConstants.S_ISREG(opened.st_mode) && opened.st_size>0,"missing_file");
      check(opened.st_size<=1024*MIB,"input_too_large");
      check(opened.st_dev==named.st_dev && opened.st_ino==named.st_ino && f.equals(f.getCanonicalFile())
          && (cwd==null || cwd.unchanged()),"checkout_changed");
      return extract(op,a,output,fd,opened.st_size);
    }finally{Os.close(fd);}
  }

  private JSONObject extract(String op,JSONObject a,File output,FileDescriptor fd,long bytes) throws Exception {
    MediaExtractor ex=new MediaExtractor();
    try{
      ex.setDataSource(fd,0,bytes);
      int video=-1,audio=-1;
      long videoUs=0,audioUs=0;
      int w=0,h=0,rotation=0;
      JSONObject r=new JSONObject().put("status","ok").put("sourceBytes",bytes);
      for(int i=0;i<ex.getTrackCount();i++){
        MediaFormat m=ex.getTrackFormat(i);
        String type=m.getString(MediaFormat.KEY_MIME);
        if(type==null)continue;
        if(type.startsWith("video/") && video<0){
          video=i;
          w=m.getInteger(MediaFormat.KEY_WIDTH);
          h=m.getInteger(MediaFormat.KEY_HEIGHT);
          if(m.containsKey(MediaFormat.KEY_ROTATION))rotation=m.getInteger(MediaFormat.KEY_ROTATION);
          r.put("video",type).put("width",w).put("height",h).put("rotation",rotation);
        }else if(type.startsWith("audio/") && audio<0){
          audio=i;
          r.put("audio",type);
        }else continue;
        if(m.containsKey(MediaFormat.KEY_DURATION)){
          long us=m.getLong(MediaFormat.KEY_DURATION);
          if(i==video)videoUs=us;else audioUs=us;
        }
      }
      check(video>=0 || audio>=0,"no_media_tracks");
      long duration=Math.max(videoUs,audioUs);
      check(duration>0 && duration<=86400000000L,"unsupported_duration");
      r.put("durationMs",(duration+999)/1000);
      if(videoUs>0)r.put("videoDurationMs",(videoUs+999)/1000);
      if(audioUs>0)r.put("audioDurationMs",(audioUs+999)/1000);
      if(op.equals("probe"))return r;
      boolean levels=op.equals("levels"),sound=levels || op.equals("audio"),mux=sound || op.equals("clip");
      check(sound?audio>=0:video>=0,sound?"no_audio":"no_video");
      long primaryUs=sound?audioUs:videoUs;
      check(primaryUs>0,"unsupported_duration");
      long ms=(primaryUs+999)/1000;
      if(!mux)check(w>0 && h>0 && (long)w*h<=16777216,"unsupported_resolution");
      long start=a.has("startMs")?a.getLong("startMs"):0;
      long end=a.has("endMs")?a.getLong("endMs"):ms;
      check(start>=0 && start<end && end<=ms,"invalid_range");
      if(levels){
        Object count=a.opt("count");
        check(!a.has("count") || count instanceof Integer || count instanceof Long,"invalid_count");
        long requested=a.optLong("count",12);
        check(requested>=1 && requested<=24,"invalid_count");
        Levels bins=new Levels(start,end,(int)Math.min(requested,end-start));
        decode(ex,audio,start,end,null,bins,r);
        poll();
        return bins.report(r);
      }
      check(output.isDirectory() || output.mkdirs(),"storage");
      check(output.getUsableSpace()>(mux?130:74)*MIB,"low_storage");
      boolean wav=sound && "wav".equals(a.optString("format"));
      check(!sound || wav || "m4a".equals(a.optString("format","m4a")),"unsupported_format");
      String ext=wav?".wav":mux?(sound?".m4a":".mp4"):".jpg";
      File temp=File.createTempFile("render-",".part",output);
      File dest=new File(output,UUID.randomUUID()+ext);
      try{
        if(wav) decode(ex,audio,start,end,temp,null,r);
        else if(mux) remux(ex,sound?-1:video,audio,rotation,start,end,temp,r);
        else render(fd,bytes,op,a,start,end,w,h,rotation,temp,r);
        poll();
        check(temp.length()>0 && temp.length()<=64*MIB,"output_size");
        check(temp.renameTo(dest),"storage");
        return r.put("path",dest.getPath()).put("bytes",dest.length());
      }finally{temp.delete();}
    }finally{ex.release();}
  }

  private void render(FileDescriptor fd,long bytes,String op,JSONObject a,long start,long end,int w,int h,
                      int rotation,File dest,JSONObject result) throws Exception {
    boolean single=op.equals("frame");
    check(single || op.equals("sheet"),"unknown_operation");
    JSONArray events=a.has("timesMs")?a.getJSONArray("timesMs"):null;
    int n=single?1:events!=null?events.length():a.has("count")?a.getInt("count"):8;
    check(n>0 && n<=24 && (single || events!=null || n>=2),"sample_count");
    double threshold=a.has("minChange")?a.getDouble("minChange"):0;
    check(threshold>=0 && threshold<=1,"change_threshold");
    int width=single?(a.has("width")?a.getInt("width"):960):320;
    check(width>=64 && width<=1280,"width");
    int cols=single?1:Math.min(4,(int)Math.ceil(Math.sqrt(n)));
    boolean portrait=rotation==90 || rotation==270;
    double scale=Math.min(1,Math.min((double)width/(portrait?h:w),(single?1440.0:360)/(portrait?w:h)));
    int fw=Math.max(1,(int)Math.round((portrait?h:w)*scale));
    int fh=Math.max(1,(int)Math.round((portrait?w:h)*scale));
    int tileW=single?fw:width,tileH=fh+(single?0:30);
    Bitmap sheet=Bitmap.createBitmap(cols*tileW,((n+cols-1)/cols)*tileH,Bitmap.Config.ARGB_8888);
    MediaMetadataRetriever reader=new MediaMetadataRetriever();
    try{
      reader.setDataSource(fd,0,bytes);
      Canvas canvas=new Canvas(sheet);
      canvas.drawColor(Color.BLACK);
      Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
      paint.setColor(Color.WHITE);paint.setTextSize(18);
      JSONArray samples=new JSONArray();
      int[] previous=null;
      for(int i=0;i<n;i++){
        poll();
        long at=single?(a.has("atMs")?a.getLong("atMs"):start):
            events==null?start+(end-start)*i/n:events.getLong(i);
        check(at>=start && at<end,"invalid_time");
        Bitmap frame=reader.getScaledFrameAtTime(at*1000,MediaMetadataRetriever.OPTION_CLOSEST,fw,fh);
        check(frame!=null,"frame_unavailable");
        try{
          int[] signature=new int[16*12];
          long change=0;
          for(int j=0;j<signature.length;j++){
            int color=frame.getPixel((2*(j%16)+1)*frame.getWidth()/32,(2*(j/16)+1)*frame.getHeight()/24);
            signature[j]=color;
            if(previous!=null)for(int shift=0;shift<24;shift+=8)
              change+=Math.abs(((color>>shift)&255)-((previous[j]>>shift)&255));
          }
          double delta=change/(255.0*3*signature.length);
          if(previous!=null && delta<threshold)continue;
          int slot=samples.length(),x=tileW*(slot%cols),y=tileH*(slot/cols);
          int left=x+(tileW-fw)/2;
          canvas.drawBitmap(frame,null,new Rect(left,y,left+fw,y+fh),paint);
          if(!single)canvas.drawText(at+" ms",x+8,y+fh+21,paint);
          samples.put(new JSONObject().put("requestedMs",at).put("change",Math.round(delta*10000)/10000.0));
          previous=signature;
        }finally{frame.recycle();}
      }
      int rows=(samples.length()+cols-1)/cols;
      Bitmap cropped=Bitmap.createBitmap(sheet,0,0,Math.min(cols,samples.length())*tileW,rows*tileH);
      try(FileOutputStream out=new FileOutputStream(dest)){
        check(cropped.compress(Bitmap.CompressFormat.JPEG,91,out),"encode_failed");
        result.put("samples",samples).put("examined",n).put("columns",Math.min(cols,samples.length()))
          .put("outputWidth",cropped.getWidth()).put("outputHeight",cropped.getHeight());
      }finally{if(cropped!=sheet)cropped.recycle();}
    }finally{sheet.recycle();reader.release();}
  }

  /** Equal time windows on the source clock. Missing samples are distinct from digital silence. */
  private static final class Levels {
    final long start,end;
    final long[] frames,squares;
    final int[] peaks;
    Levels(long start,long end,int count){
      this.start=start;
      this.end=end;
      frames=new long[count];
      squares=new long[count];
      peaks=new int[count];
    }
    void accept(ByteBuffer buf,long pts,int skip,int hz,int channels){
      buf.order(java.nio.ByteOrder.LITTLE_ENDIAN);
      while(buf.hasRemaining()){
        long us=pts+skip++*1000000L/hz;
        int bin=(int)((us-start*1000)*frames.length/((end-start)*1000));
        for(int c=0;c<channels;c++){
          int sample=buf.getShort();
          squares[bin]+=(long)sample*sample;
          peaks[bin]=Math.max(peaks[bin],Math.abs(sample));
        }
        frames[bin]++;
      }
    }
    static double db(double amplitude){
      return amplitude==0 ? -96.0 : Math.max(-96.0,Math.round(200*Math.log10(amplitude/32768))/10.0);
    }
    JSONObject report(JSONObject result)throws JSONException{
      int channels=result.getInt("channels");
      JSONArray rms=new JSONArray(),peak=new JSONArray(),samples=new JSONArray();
      for(int i=0;i<frames.length;i++){
        samples.put(frames[i]);
        rms.put(frames[i]==0 ? JSONObject.NULL : db(Math.sqrt((double)squares[i]/(frames[i]*channels))));
        peak.put(frames[i]==0 ? JSONObject.NULL : db(peaks[i]));
      }
      return result.put("startMs",start).put("endMs",end).put("count",frames.length)
          .put("frames",samples).put("rmsDbfs",rms).put("peakDbfs",peak).put("floorDbfs",-96);
    }
  }

  // Decode locally for analysis. Seek before the range, then trim on PCM frame boundaries.
  private void decode(MediaExtractor ex,int track,long start,long end,File dest,Levels levels,JSONObject result) throws Exception {
    check(end-start<=120000,"range_too_long");
    MediaFormat input=ex.getTrackFormat(track);
    ex.selectTrack(track);
    // Warm compressed decoders before measuring. Seeking directly to a short
    // window can consume its first packet as decoder priming.
    long seek=levels==null ? start : Math.max(0,start-250);
    ex.seekTo(seek*1000,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
    MediaCodec codec=MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME));
    try(RandomAccessFile out=dest==null?null:new RandomAccessFile(dest,"rw")){
      codec.configure(input,null,null,0);
      codec.start();
      if(out!=null)out.seek(44);
      long decoded=0;
      MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
      boolean drained=false;
      int rate=0,channels=0;
      byte[] chunk=new byte[16384];
      while(true){
        poll();
        if(!drained){
          int i=codec.dequeueInputBuffer(5000);
          if(i>=0){
            long pts=ex.getSampleTime();
            drained=pts<0 || pts>=end*1000;
            if(drained)codec.queueInputBuffer(i,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            else {
              ByteBuffer in=codec.getInputBuffer(i);
              check(ex.getSampleSize()<=in.capacity(),"packet_size");
              int size=ex.readSampleData(in,0);
              check(size>0,"damaged_audio");
              codec.queueInputBuffer(i,0,size,pts,0);
              ex.advance();
            }
          }
        }
        int i=codec.dequeueOutputBuffer(info,5000);
        if(i<0)continue;
        try{
          if(info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
            MediaFormat f=codec.getOutputFormat(i);
            int hz=f.getInteger(MediaFormat.KEY_SAMPLE_RATE),n=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            check(hz>0 && hz<=192000 && n>=1 && n<=2 &&
                (!f.containsKey(MediaFormat.KEY_PCM_ENCODING) || f.getInteger(MediaFormat.KEY_PCM_ENCODING)==AudioFormat.ENCODING_PCM_16BIT),"unsupported_pcm");
            check(rate==0 || (rate==hz && channels==n),"audio_format_changed");
            rate=hz;channels=n;
            int align=n*2;
            long pts=info.presentationTimeUs;
            check(pts>=-10000000 && pts<=end*1000+10000000,"invalid_timestamp");
            int from=(int)Math.min(info.size/align,(Math.max(0,start*1000-pts)*hz+999999)/1000000)*align;
            int to=(int)Math.min(info.size/align,(Math.max(0,end*1000-pts)*hz+999999)/1000000)*align;
            decoded+=to-from;
            check(decoded+44<=64*MIB,"output_size");
            ByteBuffer buf=codec.getOutputBuffer(i);
            buf.position(info.offset+from).limit(info.offset+to);
            if(levels!=null)levels.accept(buf,pts,from/align,hz,n);
            else while(buf.hasRemaining()){
              int count=Math.min(buf.remaining(),chunk.length);
              buf.get(chunk,0,count);
              out.write(chunk,0,count);
            }
          }
        }finally{codec.releaseOutputBuffer(i,false);}
        if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)break;
      }
      check(decoded>0,"no_samples");
      if(levels!=null){
        result.put("sampleRate",rate).put("channels",channels);
        return;
      }
      check(out.length()==44+decoded,"storage");
      int bytes=(int)out.length()-44;
      ByteBuffer h=ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
      h.putInt(0x46464952).putInt(36+bytes).putInt(0x45564157).putInt(0x20746d66).putInt(16)
          .putShort((short)1).putShort((short)channels).putInt(rate).putInt(rate*channels*2)
          .putShort((short)(channels*2)).putShort((short)16).putInt(0x61746164).putInt(bytes);
      out.seek(0);out.write(h.array());
      result.put("encoding","pcm_s16le").put("sampleRate",rate).put("channels",channels)
          .put("outputDurationMs",bytes*1000L/(rate*channels*2));
    }finally{codec.release();}
  }

  private void remux(MediaExtractor ex,int video,int audio,int rotation,long start,long end,File dest,JSONObject result) throws Exception {
    check(end-start<=120000,"range_too_long");
    MediaMuxer mux=new MediaMuxer(dest.getPath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
    try{
      int primary=video>=0?video:audio;
      ex.selectTrack(primary);
      ex.seekTo(start*1000,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
      if(video<0)while(ex.getSampleTime()>=0 && ex.getSampleTime()<start*1000){poll();ex.advance();}
      long base=ex.getSampleTime();
      check(base>=0 && base<end*1000,"no_samples");
      check(end*1000-base<=120000000,"keyframe_too_far");
      int v=-1,s=-1;
      if(video>=0){
        check((ex.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_SYNC)!=0,"sync_required");
        v=mux.addTrack(ex.getTrackFormat(video));
        mux.setOrientationHint(rotation);
      }
      if(audio>=0){
        s=mux.addTrack(ex.getTrackFormat(audio));
        if(video>=0)ex.selectTrack(audio);
      }
      mux.start();
      ByteBuffer buf=ByteBuffer.allocateDirect(4*1024*1024);
      MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
      long total=0,last=base;
      int count=0,videoSamples=0,audioSamples=0;
      while(ex.getSampleTrackIndex()>=0){
        poll();
        long pts=ex.getSampleTime();
        if(pts>=end*1000)break;
        int track=ex.getSampleTrackIndex();
        if(pts>=base){
          check((ex.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_ENCRYPTED)==0,"protected_media");
          check(ex.getSampleSize()>0 && ex.getSampleSize()<=buf.capacity(),"sample_size");
          buf.clear();
          int size=ex.readSampleData(buf,0);
          check(size>0 && (total+=size)<64*MIB && ++count<=50000,"output_size");
          info.set(0,size,pts-base,(ex.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_SYNC)!=0?MediaCodec.BUFFER_FLAG_KEY_FRAME:0);
          mux.writeSampleData(track==video?v:s,buf,info);
          if(track==video)videoSamples++;else audioSamples++;
          last=Math.max(last,pts);
        }
        if(!ex.advance())break;
      }
      check(video>=0?videoSamples>0:audioSamples>0,"no_samples");
      mux.stop();
      result.put("firstSampleUs",base).put("lastSampleUs",last)
          .put("videoSamples",videoSamples).put("audioSamples",audioSamples);
    }finally{mux.release();}
  }
}
