package app.vivy.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.view.KeyEvent;
import android.content.Intent;
import androidx.activity.ComponentActivity;

/** The window attaches to one process-local workspace. A job can own it without a window. */
public final class ShellActivity extends ComponentActivity {
  Main host;
  private String captureKey, captureThread;

  // A replacement can schedule the old window before a pending per-app locale
  // change. Reconcile only that window, before the first themed resource lookup.
  private abstract static class LocaleObserver extends BroadcastReceiver {
    abstract void check();
    @Override public void onReceive(Context context, Intent intent) { check(); }
  }
  private LocaleObserver localeObserver;

  @Override protected void attachBaseContext(Context base) {
    super.attachBaseContext(base);
    if (Build.VERSION.SDK_INT < 33) return;
    LocaleList requested = requestedLocales(base);
    LocaleList current = base.getResources().getConfiguration().getLocales();
    if (requested.isEmpty() || requested.equals(current)) return;
    Configuration delta = new Configuration();
    delta.setLocales(requested);
    applyOverrideConfiguration(delta);
    localeObserver = new LocaleObserver() {
      private boolean refreshing;
      @Override void check() {
        if (refreshing || isFinishing() || isDestroyed() || isChangingConfigurations()
            || requested.equals(requestedLocales(base))) return;
        refreshing = true;
        recreate();
      }
    };
  }

  @android.annotation.TargetApi(33)
  private static LocaleList requestedLocales(Context context) {
    android.app.LocaleManager manager = context.getSystemService(android.app.LocaleManager.class);
    if (manager == null) return LocaleList.getEmptyLocaleList();
    LocaleList app = manager.getApplicationLocales();
    LocaleList system = manager.getSystemLocales();
    if (app.isEmpty()) return system;
    if (system.isEmpty()) return app;
    return LocaleList.forLanguageTags(app.toLanguageTags() + "," + system.toLanguageTags());
  }

  void restoreCapture() {
    if (captureKey == null || captureThread == null) return;
    host.attachments.restoreCamera(this,captureThread,captureKey);
    captureKey = captureThread = null;
  }

  final RoomPicker roomPicker = new RoomPicker(this);
  public void onCreate(Bundle state) {
    super.onCreate(state);
    if (localeObserver != null) {
      registerReceiver(localeObserver, new IntentFilter(Intent.ACTION_LOCALE_CHANGED));
      // A second selection may have arrived between attach and registration.
      getWindow().getDecorView().post(localeObserver::check);
    }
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
  @Override protected void onDestroy() {
    if (localeObserver != null) unregisterReceiver(localeObserver);
    roomPicker.close();
    if (host != null) {
      host.attachments.closeCamera(this);
      host.detach(this);
    }
    super.onDestroy();
  }
}
