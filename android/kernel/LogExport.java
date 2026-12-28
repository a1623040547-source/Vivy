package app.vivy.android;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import androidx.core.content.FileProvider;
import java.io.*;
import java.util.UUID;

final class LogExport {
  static final int SAVE=8314;
  private static File folder(Main a){return new File(a.getCacheDir(),"diagnostic-share");}
  static void open(Main a,String scope,boolean share) {
    prepare(a,SessionLog.session(scope,a.thread),share,false);
  }
  static void all(Main a,boolean share) {
    prepare(a,SessionLog.of(a),share,true);
  }
  private static void prepare(Main a,SessionLog log,boolean share,boolean all) {
    if(a.logTicket!=null)return;
    String thread=a.thread;
    String ticket="Vivy-"+UUID.randomUUID()+".jsonl";
    a.logTicket=ticket;
    a.skills.getExportBusy().setValue(true);
    a.io.execute(()->{
      try {
        File dir=folder(a);
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
        File[] old=dir.listFiles();
        if(old!=null)for(File f:old)if(f.lastModified()<System.currentTimeMillis()-86400000L)f.delete();
        File tmp=new File(dir,ticket);
        try(OutputStream out=new BufferedOutputStream(new FileOutputStream(tmp))){
          if(all){ TraceLinks.writeIndex(a.versions.db,out); log.exportAll(out); }
          else if(log.query(new org.json.JSONObject(),out).getInt("count")==0)throw new IOException();
        }
        Uri uri=share?FileProvider.getUriForFile(a,a.getPackageName()+".diagnostics",tmp):null;
        a.runOnUiThread(()->{
          if(a.isDestroyed()||!thread.equals(a.thread)){discard(a,ticket);return;}
          try {
            if(share) {
              Intent send=new Intent(Intent.ACTION_SEND).setType("application/x-ndjson")
                  .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
              a.startActivity(Intent.createChooser(send,null));
              finish(a,ticket);
            } else {
              a.awaitingLogDestination=true;
              a.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/x-ndjson").putExtra(Intent.EXTRA_TITLE,ticket),SAVE);
            }
          }catch(Exception e){failed(a,ticket);}
        });
      }catch(Exception e){a.runOnUiThread(()->failed(a,ticket));}
    });
  }
  static void saved(Main a,int result,Intent data) {
    if(!a.awaitingLogDestination)return;
    a.awaitingLogDestination=false;
    String name=a.logTicket;
    if(name==null)return;
    if(result!=Activity.RESULT_OK){discard(a,name);return;}
    if(data==null||data.getData()==null){failed(a,name);return;}
    a.io.execute(()->{
      File src=new File(folder(a),name);
      try(InputStream in=new FileInputStream(src);OutputStream out=a.getContentResolver().openOutputStream(data.getData(),"wt")){
        byte[] b=new byte[32768];int n;
        while((n=in.read(b))!=-1)out.write(b,0,n);
      }catch(Exception e){a.runOnUiThread(()->failed(a,name));return;}
      src.delete();
      a.runOnUiThread(()->{
        finish(a,name);
        if(!a.isDestroyed())a.message(zh(a)?"日志已保存":"Log saved");
      });
    });
  }
  private static boolean zh(Main a){
    return "zh".equals(a.getResources().getConfiguration().getLocales().get(0).getLanguage());
  }
  private static void finish(Main a,String ticket){
    if(!ticket.equals(a.logTicket))return;
    a.awaitingLogDestination=false;
    a.logTicket=null;
    a.skills.getExportBusy().setValue(false);
  }
  private static void discard(Main a,String ticket){
    finish(a,ticket);
    a.io.execute(()->new File(folder(a),ticket).delete());
  }
  private static void failed(Main a,String ticket){
    discard(a,ticket);
    if(!a.isDestroyed())a.message(zh(a)?"日志导出失败":"Log export failed");
  }
}
