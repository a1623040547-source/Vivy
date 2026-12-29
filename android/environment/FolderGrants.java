package app.vivy.android;

import android.content.*;
import android.net.Uri;
import java.util.HashMap;

/** Android persists one grant per tree, shared by the workspace and connection store. */
final class FolderGrants {
  private static final int BOTH=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
  private static final HashMap<Uri,Integer> pending=new HashMap<>();
  private static final HashMap<Uri,Integer> deferred=new HashMap<>();
  private FolderGrants() {}

  static synchronized int begin(Context context,Uri tree) {
    int missing=BOTH;
    ContentResolver resolver=context.getContentResolver();
    for(UriPermission permission:resolver.getPersistedUriPermissions()) {
      if(!tree.equals(permission.getUri())) continue;
      if(permission.isReadPermission())missing&=~Intent.FLAG_GRANT_READ_URI_PERMISSION;
      if(permission.isWritePermission())missing&=~Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    }
    if(missing!=0)resolver.takePersistableUriPermission(tree,missing);
    pending.put(tree,pending.getOrDefault(tree,0)+1);
    return missing;
  }

  static synchronized void finish(Context context,Uri tree,int failedFlags) {
    int remaining=pending.getOrDefault(tree,0)-1;
    if(remaining>0) pending.put(tree,remaining); else pending.remove(tree);
    release(context,tree,failedFlags);
  }

  static synchronized void release(Context context,Uri tree,int flags) {
    if(tree==null)return;
    if(pending.containsKey(tree)) {
      if(flags!=0)deferred.put(tree,flags|deferred.getOrDefault(tree,0));
      return;
    }
    Integer held=deferred.remove(tree);
    if(held!=null)flags|=held;
    if(flags==0)return;
    for(String key:new String[]{"shared.space","vault"})
      if(tree.toString().equals(context.getSharedPreferences(key,0).getString("tree","")))return;
    try { context.getContentResolver().releasePersistableUriPermission(tree,flags & BOTH); }
    catch(SecurityException ignored) {}
  }
}
