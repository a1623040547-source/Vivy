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
          if(a.isDestroyed()||!thread.equals(a.thread)){a.logTicket=null;return;}
          try {
            if(share) {
              a.logTicket=null;
              Intent send=new Intent(Intent.ACTION_SEND).setType("application/x-ndjson")
                  .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
              a.startActivity(Intent.createChooser(send,null));
            } else a.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/x-ndjson").putExtra(Intent.EXTRA_TITLE,ticket),SAVE);
          }catch(Exception e){failed(a);}
        });
      }catch(Exception e){a.runOnUiThread(()->failed(a));}
    });
  }
  static void saved(Main a,int result,Intent data) {
    String name=a.logTicket;a.logTicket=null;
    if(result!=Activity.RESULT_OK||name==null||data==null||data.getData()==null)return;
    a.io.execute(()->{
      File src=new File(folder(a),name);
      try(InputStream in=new FileInputStream(src);OutputStream out=a.getContentResolver().openOutputStream(data.getData(),"wt")){
        byte[] b=new byte[32768];int n;
        while((n=in.read(b))!=-1)out.write(b,0,n);
      }catch(Exception e){a.runOnUiThread(()->a.message("Log export failed"));}
      finally{src.delete();}
    });
  }
  private static void failed(Main a){a.logTicket=null;a.message("Session log unavailable");}
}
