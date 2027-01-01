package app.vivy.android;

import android.os.Bundle;
import android.view.KeyEvent;
import android.content.Intent;
import androidx.activity.ComponentActivity;

/** The window attaches to one process-local workspace. A job can own it without a window. */
public final class ShellActivity extends ComponentActivity {
  Main host;
  private String captureKey, captureThread;

  void restoreCapture() {
    if (captureKey == null || captureThread == null) return;
    host.attachments.restoreCamera(this,captureThread,captureKey);
    captureKey = captureThread = null;
  }

  final RoomPicker roomPicker = new RoomPicker(this);
  public void onCreate(Bundle state) {
    super.onCreate(state);
    if (state != null) {
      captureKey = state.getString("capture.key");
      captureThread = state.getString("capture.thread");
    }
    host=Main.acquire(this);
    host.attach(this,state);
    if(state==null){
      host.outcomeIntent(getIntent());
      RoomShares.INSTANCE.receive(this,getIntent());
    }
  }
  @Override protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    host.pages.readWindow(null);
    host.outcomeIntent(intent);
    RoomShares.INSTANCE.receive(this,intent);
  }
  @Override public void onRequestPermissionsResult(int code,String[] names,int[] results) {
    super.onRequestPermissionsResult(code,names,results);
    PermissionFlow.complete(this,code,names,results);
  }
  protected void onActivityResult(int code,int result,Intent intent) {
    super.onActivityResult(code,result,intent);
    if(code!=ChatGptOAuth.BROWSER)host.onActivityResult(code,result,intent);
  }
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    host.save(state);
    if (captureKey != null) {
      state.putString("capture.key",captureKey);
      state.putString("capture.thread",captureThread);
    } else host.attachments.saveCamera(this,state);
  }
  public boolean onKeyDown(int code,KeyEvent event) {
    return host.onKeyDown(code,event) || super.onKeyDown(code,event);
  }
  protected void onResume(){super.onResume(); host.onResume();}
  protected void onPause(){host.onPause(); super.onPause();}
  protected void onStop(){host.onStop(); super.onStop();}
  public void onTrimMemory(int level){super.onTrimMemory(level); if(host!=null)host.attachments.trim();}
  protected void onDestroy(){roomPicker.close();if(host!=null){host.attachments.closeCamera(this);host.detach(this);} super.onDestroy();}
}
