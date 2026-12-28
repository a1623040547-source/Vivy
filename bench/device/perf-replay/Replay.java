package local.qa.vivy.perf;
import android.app.*;
import android.content.*;
import android.database.sqlite.*;
import android.graphics.*;
import android.os.*;
import android.system.Os;
import android.view.*;
import android.view.accessibility.*;
import java.io.*;
import java.util.*;
import java.security.MessageDigest;
import java.util.concurrent.CopyOnWriteArrayList;
import org.json.*;

public final class Replay extends Instrumentation {
  Bundle args; Context ctx; UiAutomation ui;
  final List<Long> frames=new CopyOnWriteArrayList<>();
  final List<String> timings=new CopyOnWriteArrayList<>();
  void trace(FrameMetrics f,int drop){
    frames.add(f.getMetric(FrameMetrics.TOTAL_DURATION)/1000000);
    StringBuilder line=new StringBuilder();
    for(int id:new int[]{FrameMetrics.TOTAL_DURATION,FrameMetrics.UNKNOWN_DELAY_DURATION,FrameMetrics.INPUT_HANDLING_DURATION,FrameMetrics.ANIMATION_DURATION,FrameMetrics.LAYOUT_MEASURE_DURATION,FrameMetrics.DRAW_DURATION,FrameMetrics.SYNC_DURATION,FrameMetrics.COMMAND_ISSUE_DURATION,FrameMetrics.SWAP_BUFFERS_DURATION,FrameMetrics.GPU_DURATION,FrameMetrics.DEADLINE})line.append(f.getMetric(id)/1000).append(',');
    timings.add(line.toString()+drop);
  }
  public void onCreate(Bundle b){args=b;start();}
  void check(boolean v,String reason){if(!v)throw new AssertionError(reason);}
  void note(String x){Bundle b=new Bundle();b.putString("obs",x);sendStatus(2,b);}
  long time(){return SystemClock.elapsedRealtime();}
  void seed(SQLiteDatabase db,boolean history,boolean heavy)throws Exception{
    long now=System.currentTimeMillis();
    db.beginTransaction();
    try{
      if(history){
        for(int k=0;k<2;k++){
          String project="local.qa.thing"+k;
          for(int i=0;i<1500;i++)
            db.execSQL("INSERT OR IGNORE INTO space_nodes VALUES(?,?,?,?,?,?,?,?,?)",
               new Object[]{"@device",project+"-"+i,"app/"+project,i==0?"":project+"-"+(i-1),"","Thing "+k,now+i,"{}",1});
        }
      }else{
        for(int k=0;k<10;k++){
          String id="perf-"+k;
          String title=k==0?"Long Atlas":k==1?"Paper Birch":k<4?"Same project":"Notes "+k;
          int n=k==0?2000:10;
          db.execSQL("INSERT OR REPLACE INTO chats VALUES(?,?,?,?)",new Object[]{id,title,now-k*2000,n});
          if(k==1)db.execSQL("INSERT OR REPLACE INTO chat_state VALUES(?,'pin','1')",new Object[]{id});
          if(k==2||k==3)db.execSQL("INSERT OR REPLACE INTO space_context VALUES(?,'@device',?)",new Object[]{id,"/local/local.qa.thing"+(k-2)});
          String block=String.join(" ",Collections.nCopies(75,"Compare the forecast to the last approved estimate. Check the expenses and validate the running totals."));
          for(int i=1;i<=n;i++){
            String body=i==n?"Final entry "+k:i==n-1?"Receipts "+k:"Item "+i+" "+title+" "+(k==0&&heavy?block:"baseline");
            db.execSQL("INSERT OR REPLACE INTO turns(thread,seq,role,body) VALUES(?,?,?,?)",new Object[]{id,i,i%2==0?"assistant":"user",body});
          }
        }
      }
      db.setTransactionSuccessful();
    }finally{db.endTransaction();}
  }
  void files(SQLiteDatabase db)throws Exception{
    String thread="perf-0";
    File dir=new File(ctx.getNoBackupFilesDir(),"codex/"+UUID.nameUUIDFromBytes(thread.getBytes("UTF-8"))+"/imports");
    dir.mkdirs();
    for(int i=0;i<6;i++){
      byte[] content=new byte[1024*1024];
      Arrays.fill(content,(byte)(65+i));
      String sha=String.format(Locale.US,"%064x",new java.math.BigInteger(1,MessageDigest.getInstance("SHA-256").digest(content)));
      String name="Report"+i+".txt";
      File f=new File(dir,sha);
      try(FileOutputStream stream=new FileOutputStream(f)){stream.write(content);}
      JSONObject info=new JSONObject().put("name",name).put("format","TXT").put("bytes",content.length).put("sha256",sha).put("type","text/plain").put("path",f.getPath());
      db.execSQL("INSERT OR REPLACE INTO imports VALUES(?,?,?,?,?)",new Object[]{thread,1999,i,sha,info.toString()});
      db.execSQL("INSERT OR REPLACE INTO chat_attachments VALUES(?,?,?,?,?,NULL)",new Object[]{thread,1999,i,name,"TXT · 1048576 B"});
    }
  }
  void fill(int count,int kib,String stem)throws Exception {
    File dir=new File(ctx.getCacheDir(),"pressure-"+stem);dir.mkdirs();
    long start=time(),limit=3072L<<20,needed=(long)count*kib*1024;
    check(dir.getUsableSpace()>needed+limit,"Insufficient free space");
    byte[] data=new byte[Math.min(kib,1024)*1024];
    new Random(1234).nextBytes(data);
    long blocks=0;
    for(int i=0;i<count;i++){
      if(i%64==0)check(dir.getUsableSpace()>limit,"Stop: 3GiB free limit");
      File f=new File(dir,"item-"+i);
      try(FileOutputStream stream=new FileOutputStream(f)){
        for(int j=0;j<kib;j+=1024){data[0]=(byte)i;data[1]=(byte)j;data[2]=(byte)(i>>8);data[3]=(byte)(j>>8);stream.write(data);}
        if(kib>=1024)stream.getFD().sync();
      }
      blocks+=Os.stat(f.getAbsolutePath()).st_blocks*512;
      if(i>0&&i%1024==0)note("files "+i+" allocated="+blocks+" free="+dir.getUsableSpace());
    }
    note(stem+" files="+count+" logical="+needed+" allocated="+blocks+" free="+dir.getUsableSpace()+" ms="+(time()-start));
    check(blocks>=needed,"Unexpected sparse data");
  }
  long[] io(){
    long[] v={android.os.Process.getElapsedCpuTime(),0,0};
    try(BufferedReader r=new BufferedReader(new FileReader("/proc/self/stat"))){
      String line=r.readLine();String[] p=line.substring(line.lastIndexOf(')')+2).split(" ");
      v[1]=Long.parseLong(p[7]);v[2]=Long.parseLong(p[9]);
    }catch(Exception e){v[1]=v[2]=-1;}
    return v;
  }
  AccessibilityNodeInfo walk(AccessibilityNodeInfo n,String name){
    if(n==null)return null;
    String label=Objects.toString(n.getText(),Objects.toString(n.getContentDescription(),""));
    if(n.isVisibleToUser()&&(label.equals(name)||name.equals("#long")&&label.contains("forecast")||name.equals("#edit")&&n.isEditable()))return n;
    for(int i=0;i<n.getChildCount();i++){
      AccessibilityNodeInfo child=walk(n.getChild(i),name);if(child!=null)return child;
    }
    return null;
  }
  AccessibilityNodeInfo find(String name,long timeout){
    long start=time();
    do {
      ui.clearCache();
      AccessibilityNodeInfo node=walk(ui.getRootInActiveWindow(),name);
      if(node!=null)return node;
      SystemClock.sleep(30);
    }while(time()-start<timeout);
    throw new AssertionError(name+" missing");
  }
  void touch(int x,int y,int action,long down){
    MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
    e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
    ui.injectInputEvent(e,false);e.recycle();
  }
  void measure(String label,String source,String target)throws Exception{
    measure(label,source,target,"Notes 9");
  }
  void measure(String label,String source,String target,String query)throws Exception{
    SystemClock.sleep(400);
    AccessibilityNodeInfo n=find(source,5000);
    Rect b=new Rect();n.refresh();n.getBoundsInScreen(b);
    frames.clear();timings.clear();
    long[] a=io();long t=time();
    if(source.equals("#edit")){
      Bundle text=new Bundle();text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,query);
      check(n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,text),"Search rejected");
    }else{
      long down=SystemClock.uptimeMillis();touch(b.centerX(),b.centerY(),0,down);SystemClock.sleep(22);touch(b.centerX(),b.centerY(),1,down);
    }
    find(target,18000);
    long latency=time()-t;
    SystemClock.sleep(400);
    List<Long> durations=new ArrayList<>(frames);
    Collections.sort(durations);note("stages "+label+" "+String.join(";",timings));
    long[] z=io();for(int i=0;i<3;i++)z[i]-=a[i];
    note(label+" visibleMs="+latency+" pssKiB="+Debug.getPss()+" cpuMs_minor_major="+Arrays.toString(z)+" framesMs="+durations);
  }
  void back(){sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);SystemClock.sleep(700);}
  // This workload tests header fan-out separately from the media/cache fixture.
  void archive()throws Exception{
    try(SQLiteDatabase db=ctx.openOrCreateDatabase("versions",0,null)){
      db.beginTransaction();
      try(SQLiteStatement insert=db.compileStatement("INSERT INTO chats(id,title,updated,n) VALUES(?,?,?,1)")){
        for(int i=0;i<10000;i++){
          insert.bindString(1,"header-"+i);
          insert.bindString(2,i==9999?"林间旧稿":"Archive "+i);
          insert.bindLong(3,1700000000000L-i);
          insert.executeInsert();
        }
        db.setTransactionSuccessful();
      }finally{db.endTransaction();}
      try{exercise();}finally{db.delete("chats","id GLOB 'header-[0-9]*'",null);}
    }
  }
  void exercise()throws Exception{
    ui=getUiAutomation();
    long t=time();
    Activity activity=startActivitySync(new Intent().setClassName(ctx,"app.vivy.android.ShellActivity").setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    activity.getWindow().addOnFrameMetricsAvailableListener((w,f,d)->trace(f,d),new Handler(Looper.getMainLooper()));
    find("Open sidebar",20000);
    note("startup visibleMs="+(time()-t)+" pssKiB="+Debug.getPss());
    SystemClock.sleep(1200);
    if(args.getString("op").equals("archive")){
      measure("first","Open sidebar","Archive 0");
      // The first result is cached, but a full page of matches is not.
      measure("broad","#edit","More options for Archive 90","archive 9");
      measure("rare","#edit","More options for 林间旧稿","旧稿");
      measure("clear","#edit","Archive 0","");
      check(walk(ui.getRootInActiveWindow(),"林间旧稿")==null,"Stale result after clear");
      note("archive done");return;
    }
    measure("first","Open sidebar","Long Atlas");
    measure("close","Close sidebar","Open sidebar");
    measure("repeat","Open sidebar","Long Atlas");
    measure("search","#edit","More options for Notes 9");
    back();
    try{find("Open sidebar",500);}catch(AssertionError hidden){back();}
    measure("reopen","Open sidebar","Workspace");
    boolean details=args.getString("op").equals("detail");
    measure("workspace","Workspace",details?"Thing 0":"On this device");
    back();
    measure("sidebarSkills","Open sidebar","Skills");
    measure("skills","Skills","Vivy Core");
    measure("core","Vivy Core","Observability");
    measure("observability","Observability","Application");
    back();back();back();
    measure("reopenLong","Open sidebar","Long Atlas");
    measure("long","Long Atlas","Final entry 0");
    AccessibilityNodeInfo card=find("Report0.txt",5000);
    while(card!=null&&!card.isScrollable())card=card.getParent();
    if(card!=null){
      for(int index=0;index<4;index++) {
        if(!card.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))break;
        SystemClock.sleep(460);card.refresh();
      }
      try{find("Report5.txt",1200);note("reached sixth file");}catch(AssertionError no){throw no;}
    }

    measure("fromLong","Open sidebar","Paper Birch");
    measure("short","Paper Birch","Final entry 1");
    measure("sidebarReturn","Open sidebar","Long Atlas");
    measure("return","Long Atlas","Final entry 0");
    if(details){
      drag(760,1530);
      String old=ctx.getSharedPreferences("reading",0).getString("perf-0","");
      check(!old.isEmpty(),"No reading anchor after scrolling");
      note("anchor before="+old);
      capture("before");
      measure("anchorSidebar","Open sidebar","Paper Birch");
      measure("anchorSwitch","Paper Birch","Final entry 1");
      measure("anchorSidebarBack","Open sidebar","Long Atlas");
      measure("anchorBack","Long Atlas","#long");
      SystemClock.sleep(600);
      String restored=ctx.getSharedPreferences("reading",0).getString("perf-0","");
      capture("after");
      note("anchor after="+restored+" equal="+restored.equals(old));
      for(int i=0;i<2;i++)drag(1500,460);
      find("Final entry 0",5000);
    }
    measure("newChat","New chat","What’s on your mind?");
    note("done");
  }
  void drag(int start,int stop) {
    long t=SystemClock.uptimeMillis();
    touch(610,start,0,t);
    for(int i=1;i<=16;i++){SystemClock.sleep(28);touch(610,start+(stop-start)*i/16,2,t);}
    SystemClock.sleep(125);touch(610,stop,1,t);SystemClock.sleep(900);
  }
  void capture(String name)throws Exception {
    Bitmap b=ui.takeScreenshot();
    check(b!=null,"No screenshot");
    try(FileOutputStream out=new FileOutputStream(new File(ctx.getExternalFilesDir(null),name+".png"))){
      b.compress(Bitmap.CompressFormat.PNG,100,out);
    }
    b.recycle();
  }
  public void onStart(){
    Bundle result=new Bundle();
    try{
      ctx=getTargetContext();
      check(Build.FINGERPRINT.contains("sdk") && "Perf567".equals(args.getString("isolated")),"Requires dedicated Perf567 AVD");
      String op=args.getString("op");
      check(Arrays.asList("archive","detail","count","history","files","heavy","bulk","many").contains(op),"Unknown operation");
      try(SQLiteDatabase source=SQLiteDatabase.openDatabase(ctx.getDatabasePath("versions").getPath(),null,SQLiteDatabase.OPEN_READONLY)){
        check(android.database.DatabaseUtils.longForQuery(source,"SELECT count(*) FROM chats WHERE id NOT GLOB 'perf-[0-9]'",null)==0,"Requires a clean synthetic fixture");
      }
      if(op.equals("archive"))archive();
      else if(op.equals("detail"))exercise();
      else if(op.equals("count")){
        for(String name:new String[]{"bulk","many"}){
          File[] files=new File(ctx.getCacheDir(),"pressure-"+name).listFiles();
          check(files!=null,"Missing set "+name);
          long alloc=0,logical=0;
          for(File f:files){alloc+=Os.stat(f.getAbsolutePath()).st_blocks*512;logical+=f.length();}
          note(name+" files="+files.length+" logical="+logical+" allocated="+alloc);
        }
      }
      else if(op.equals("bulk"))fill(380,16384,"bulk");
      else if(op.equals("many"))fill(16384,4,"many");
      else try(SQLiteDatabase db=ctx.openOrCreateDatabase("versions",0,null)){
        if(op.equals("files"))files(db);else seed(db,op.equals("history"),op.equals("heavy"));
        note("prepared "+op+" size "+ctx.getDatabasePath("versions").length());
      }
    }catch(Throwable e){result.putString("error",android.util.Log.getStackTraceString(e));}
    finish(result.isEmpty()?-1:0,result);
  }
}
