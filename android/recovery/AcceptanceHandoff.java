package app.vivy.android;

import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.*;
import org.json.*;

/** The private brief stays on the device. A signed APK carries a locator and runnable tests. */
final class AcceptanceHandoff {
  private AcceptanceHandoff() {}

  private static PackageInfo info(Context c, String name) throws Exception {
    return c.getPackageManager().getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES);
  }

  static JSONObject issue(Main a, JSONObject draft) throws Exception {
    JSONObject ticket = new JSONObject()
        .put("id",UUID.randomUUID().toString())
        .put("target",Pairing.target(a))
        .put("build",LocalBuild.nextCode(a))
        .put("from",a.getPackageName())
        .put("signer",Updates.certificate(info(a,a.getPackageName())))
        .put("source",UpgradeJournal.digest(draft));
    a.task.put("acceptance",AcceptanceLedger.create(a,ticket)).put("transfer",ticket);
    return ticket;
  }

  private static byte[] recipe(String apk) throws Exception {
    try (ZipFile zip = new ZipFile(apk)) {
      ZipEntry e = zip.getEntry("assets/initial-checks.json");
      if (e == null || e.getSize()<1 || e.getSize()>65536) throw new IOException();
      try (DataInputStream in = new DataInputStream(zip.getInputStream(e))) {
        byte[] bytes=new byte[(int)e.getSize()];
        in.readFully(bytes);
        return bytes;
      }
    }
  }

  static void checkPackage(File file, String expected) throws Exception {
    if (!Gateway.hash(recipe(file.getPath())).equals(expected)) throw new IOException("Checks changed");
  }

  static void grant(Main a, JSONObject handoff) throws Exception {
    JSONObject ticket=a.task.getJSONObject("transfer");
    String id=ticket.getString("id");
    if (!ticket.getString("source").equals(handoff.getString("source"))
        || ticket.getLong("build")!=handoff.getLong("version")
        || AcceptanceLedger.find(a.versions.db,a.thread,id)==null) throw new IOException();
    checkPackage(a.builder.ready,a.task.getString("recipeHash"));
    a.versions.db.execSQL("INSERT OR REPLACE INTO acceptance_grants VALUES(?,?,?,?)",
        new Object[]{id,a.thread,ticket.toString(),handoff.getString("signer")});
  }

  // Called only by the peer whose signed, installed APK contains the exact approved ticket.
  static Bundle serve(Context c, String caller, String id, Bundle args) throws Exception {
    if (!Pairing.target(c).equals(caller) || id == null || id.length()!=36
        || c.getPackageManager().checkSignatures(c.getPackageName(), caller) != PackageManager.SIGNATURE_MATCH
        || c.getPackageManager().getPackageUid(caller,0)!=Binder.getCallingUid())
      throw new SecurityException();
    try (SQLiteDatabase db=c.openOrCreateDatabase("versions",Context.MODE_PRIVATE,null);
        Cursor row=db.rawQuery("SELECT thread,ticket,signer FROM acceptance_grants WHERE id=?",
            new String[]{id})) {
      if (!row.moveToFirst()) throw new SecurityException();
      JSONObject ticket=new JSONObject(row.getString(1));
      PackageInfo installed=info(c,caller);
      if (!id.equals(ticket.getString("id"))
          || !c.getPackageName().equals(ticket.getString("from"))
          || !row.getString(2).equals(Updates.certificate(installed))
          || ticket.getLong("build")!=installed.getLongVersionCode()
          || !ticket.getString("target").equals(caller)) throw new SecurityException();
      String apk=c.getPackageManager().getApplicationInfo(caller,0).sourceDir;
      JSONObject actual=new JSONObject(new String(recipe(apk),StandardCharsets.UTF_8));
      if (!EnvironmentStore.same(actual.getJSONObject("transfer"), ticket))
        throw new SecurityException();
      String thread=row.getString(0);
      JSONObject record=AcceptanceLedger.find(db,thread,id);
      if (record==null || !record.getString("source").equals(ticket.getString("source")))
        throw new SecurityException();
      Bundle response=new Bundle();
      if (args==null || !args.containsKey("receipt")) {
        response.putString("brief",record.toString());
        return response;
      }
      String data=args.getString("receipt");
      if (data==null || data.length()>65536) throw new IOException();
      JSONObject incoming=SpaceAcceptance.snapshot(new JSONObject(data));
      if (!id.equals(incoming.getString("id"))
          || !caller.equals(incoming.getString("package"))
          || ticket.getLong("build") != incoming.getLong("build")
          || !record.getString("job").equals(incoming.getString("job"))
          || !record.getString("source").equals(incoming.getString("source"))
          || !AcceptanceLedger.labels(record).toString().equals(AcceptanceLedger.labels(incoming).toString()))
        throw new SecurityException();
      JSONArray items=record.getJSONArray("items");
      for(int i=0;i<items.length();i++){
        JSONObject item=items.getJSONObject(i), returned=incoming.getJSONArray("items").getJSONObject(i);
        if (!item.getString("id").equals(returned.getString("id"))) throw new SecurityException();
        item.put("status",returned.getString("status")).put("evidence",returned.getJSONArray("evidence"));
      }
      // This is the peer's receipt. It can never validate a source-side activation.
      JSONArray gaps=new JSONArray();
      for(int i=0;i<items.length();i++)
        if (!"covered".equals(items.getJSONObject(i).optString("status"))) gaps.put(i+1);
      record.put("stage",incoming.getString("stage")).put("peerReported",true)
          .put("pending",incoming.getJSONArray("pending")).put("unobserved",incoming.getJSONArray("unobserved"))
          .put("gaps",gaps);
      if ("verified".equals(record.optString("stage")) && !InstallReceipts.covered(record))
        record.put("stage", "awaitingEvidence");
      AcceptanceLedger.save(db,thread,record);
      Updates.peerReported(thread);
      return response;
    }
  }

  private static Bundle contact(Context c, JSONObject ticket, Bundle args) throws Exception {
    String from=ticket.getString("from"), to=c.getPackageName();
    if (!to.equals(ticket.getString("target"))
        || !Pairing.target(c).equals(from)
        || c.getPackageManager().checkSignatures(to,from)!=PackageManager.SIGNATURE_MATCH
        || !ticket.getString("signer").equals(Updates.certificate(info(c,from))))
      throw new SecurityException();
    String authority=from+".pair";
    ProviderInfo p=c.getPackageManager().resolveContentProvider(authority,0);
    if (p==null || !from.equals(p.packageName)) throw new SecurityException();
    return c.getContentResolver().call(Uri.parse("content://"+authority),
        "acceptance",ticket.getString("id"),args);
  }

  static JSONObject fetch(Context c, JSONObject ticket, int count) throws Exception {
    JSONObject record=new JSONObject(contact(c,ticket,null).getString("brief"));
    if (!record.getString("id").equals(ticket.getString("id"))
        || !ticket.getString("source").equals(record.getString("source"))
        || !ticket.getString("target").equals(record.getString("package"))
        || ticket.getLong("build")!=record.getLong("build")
        || record.getJSONArray("items").length()!=count) throw new SecurityException();
    // Never borrow evidence from another installation, including a reinstall of the same file.
    JSONArray items = record.getJSONArray("items");
    for(int i=0;i<items.length();i++)
      items.getJSONObject(i).put("status","pending").put("evidence",new JSONArray());
    record.remove("peerReported");
    return record.put("stage","built");
  }

  static void returnEvidence(Main a, JSONObject record) {
    try {
      JSONObject journal=new JSONObject(a.versions.get("upgrade","{}"));
      JSONObject ticket=journal.getJSONObject("task").optJSONObject("transfer");
      if (ticket==null || !record.optString("id").equals(ticket.optString("id"))
          || !a.getPackageName().equals(ticket.optString("target"))) return;
      Bundle data=new Bundle();
      data.putString("receipt",SpaceAcceptance.snapshot(record).toString());
      Context c=a.getApplicationContext();
      a.io.execute(()->{
        try { contact(c,ticket,data); }
        catch (Exception ignored) { /* The local receipt remains authoritative if the peer is gone. */ }
      });
    } catch (Exception ignored) {}
  }
}
