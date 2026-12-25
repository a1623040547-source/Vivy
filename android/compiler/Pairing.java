package app.vivy.android;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

public final class Pairing extends ContentProvider {
  static String target(Context context) {
    return AppIdentity.targetOf(context.getPackageName());
  }

  static String label(Context context) {
    return AppIdentity.nameOf(target(context));
  }

  @Override
  public synchronized Bundle call(String method, String arg, Bundle extras) {
    if (!"acceptance".equals(method)) throw new SecurityException("Unsupported operation");
    try {
      return AcceptanceHandoff.serve(getContext(), getCallingPackage(), arg, extras);
    } catch (Exception denied) {
      throw new SecurityException("Acceptance unavailable");
    }
  }

  public boolean onCreate() {
    return true;
  }

  public Cursor query(Uri u, String[] p, String w, String[] args, String order) {
    return null;
  }

  public String getType(Uri u) {
    return null;
  }

  public Uri insert(Uri u, ContentValues values) {
    throw new UnsupportedOperationException();
  }

  public int update(Uri u, ContentValues v, String w, String[] a) {
    throw new UnsupportedOperationException();
  }

  public int delete(Uri u, String w, String[] a) {
    throw new UnsupportedOperationException();
  }
}
