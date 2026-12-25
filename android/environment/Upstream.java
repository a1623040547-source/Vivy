package app.vivy.android;

import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** A release is the common parent, independent of the APK version on either device slot. */
final class Upstream {
  private static final String ASSET = "upstream.gz";

  private Upstream() {}

  private static String digest(JSONObject source) throws Exception {
    StringBuilder index = new StringBuilder();
    TreeSet<String> paths = new TreeSet<>();
    source.keys().forEachRemaining(paths::add);
    for (String path : paths) {
      if (path.contains("\n") || !(source.get(path) instanceof String))
        throw new IOException("Invalid release file");
      index.append(path).append(' ').append(EnvironmentStore.hash(source.getString(path))).append('\n');
    }
    return EnvironmentStore.hash(index.toString());
  }

  static final class Release {
    final JSONObject source;
    final String id;
    final long build;

    Release(JSONObject source, long build) throws Exception {
      if (build < 1 || source.length() < 1 || source.length() > Versions.MAX_FILES
          || source.toString().getBytes(StandardCharsets.UTF_8).length > Versions.MAX_BYTES)
        throw new IOException("Invalid release size");
      this.source = source;
      this.build = build;
      id = digest(source);
    }

    byte[] encode() throws Exception {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
        out.write(new JSONObject().put("build", build).put("id", id).put("files", source)
            .toString().getBytes(StandardCharsets.UTF_8));
      }
      return bytes.toByteArray();
    }

    static Release decode(InputStream in) throws Exception {
      JSONObject record = read(new GZIPInputStream(in));
      Release result = new Release(record.getJSONObject("files"), record.getLong("build"));
      if (!result.id.equals(record.getString("id"))) throw new IOException("Invalid release identity");
      return result;
    }
  }

  private static JSONObject read(InputStream stream) throws Exception {
    try (InputStream in = stream) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buffer = new byte[16384];
      int count;
      while ((count = in.read(buffer)) != -1) {
        if (bytes.size() + count > Versions.MAX_BYTES + 1024)
          throw new IOException("Release exceeds workspace limits");
        bytes.write(buffer, 0, count);
      }
      return new JSONObject(bytes.toString("UTF-8"));
    }
  }

  static boolean canMerge(Context c) {
    return AppIdentity.WAW.equals(c.getPackageName()) &&
        c.getPackageManager().checkSignatures(AppIdentity.WAW, AppIdentity.VIVY)
            == PackageManager.SIGNATURE_MATCH;
  }

  private static Release installed(Context c) throws Exception {
    if (!canMerge(c)) throw new SecurityException();
    PackageManager pm = c.getPackageManager();
    PackageInfo before = pm.getPackageInfo(AppIdentity.VIVY, 0);
    String path = before.applicationInfo.sourceDir;
    Release release;
    try (ZipFile zip = new ZipFile(path)) {
      ZipEntry ancestor = zip.getEntry("assets/" + ASSET);
      release = ancestor == null
          ? new Release(read(zip.getInputStream(zip.getEntry("assets/source.json"))),
              before.getLongVersionCode())
          : Release.decode(zip.getInputStream(ancestor));
    }
    PackageInfo after = pm.getPackageInfo(AppIdentity.VIVY, 0);
    if (!path.equals(after.applicationInfo.sourceDir) || after.lastUpdateTime != before.lastUpdateTime
        || !canMerge(c)) throw new SecurityException();
    return release;
  }

  private static Release parent(Context c) throws Exception {
    try (InputStream in = c.getAssets().open(ASSET)) {
      return Release.decode(in);
    } catch (FileNotFoundException missing) {
      if (!AppIdentity.VIVY.equals(c.getPackageName()) || UpgradeJournal.peerSeed(c)) return null;
      long build = c.getPackageManager().getPackageInfo(AppIdentity.VIVY, 0).getLongVersionCode();
      return new Release(read(c.getAssets().open("source.json")), build);
    }
  }

  private static SQLiteDatabase database(Context c) {
    return SQLiteDatabase.openDatabase(c.getDatabasePath("versions").getPath(), null,
        SQLiteDatabase.OPEN_READONLY);
  }

  static void open(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS upstream_bases(id TEXT PRIMARY KEY,body BLOB NOT NULL)");
    db.execSQL("CREATE TABLE IF NOT EXISTS upstream_drafts(rev TEXT PRIMARY KEY,base TEXT NOT NULL)");
    db.execSQL("CREATE TRIGGER IF NOT EXISTS drop_upstream AFTER DELETE ON revisions BEGIN"
        + " DELETE FROM upstream_drafts WHERE rev=old.id;"
        + " DELETE FROM upstream_bases WHERE id NOT IN (SELECT base FROM upstream_drafts); END");
  }

  private static String draft(Versions v) {
    String ref = v.get("draft", "");
    return ref.startsWith(EnvironmentStore.PREFIX) ? ref.substring(4) : "";
  }

  private static String base(Versions v) {
    String rev = draft(v);
    if (rev.isEmpty()) return "";
    try (Cursor row = v.db.rawQuery("SELECT base FROM upstream_drafts WHERE rev=?", new String[]{rev})) {
      return row.moveToFirst() ? row.getString(0) : "";
    }
  }

  static boolean pending(Versions v) {
    return !base(v).isEmpty();
  }

  static void advance(Versions v, String prior) {
    String next = draft(v);
    if (!next.isEmpty() && !prior.isEmpty())
      v.db.execSQL("INSERT OR REPLACE INTO upstream_drafts SELECT ?,base FROM upstream_drafts"
          + " WHERE rev=?", new Object[]{next, prior});
  }

  private static Release pinned(SQLiteDatabase db, String rev, String expected) throws Exception {
    try (Cursor row = db.rawQuery("SELECT body FROM upstream_bases b JOIN upstream_drafts d ON"
        + " b.id=d.base WHERE d.rev=? AND d.base=?", new String[]{rev, expected})) {
      if (!row.moveToFirst()) throw new IOException("Release reference expired");
      Release release = Release.decode(new ByteArrayInputStream(row.getBlob(0)));
      if (!expected.equals(release.id)) throw new IOException("Wrong release");
      return release;
    }
  }

  static JSONObject protectedSource(Versions v, JSONObject seed) throws Exception {
    String key = base(v);
    return key.isEmpty() ? seed : pinned(v.db, draft(v), key).source;
  }

  static JSONObject ticket(Main a) throws Exception {
    Versions v = a.versions;
    String key = base(v);
    if (key.isEmpty()) return null;
    String rev = draft(v);
    if (!EnvironmentStore.same(v.draft, v.store.read(rev))) throw new IOException("Stale draft");
    return new JSONObject().put("revision", rev).put("base", key);
  }

  static void pack(Context c, JSONObject request, File assets) throws Exception {
    JSONObject ticket = request.optJSONObject("upstream");
    Release release;
    if (ticket != null) {
      try (SQLiteDatabase db = database(c)) {
        release = pinned(db, ticket.getString("revision"), ticket.getString("base"));
      }
    } else release = parent(c);
    if (release != null)
      try (OutputStream out = new FileOutputStream(new File(assets, ASSET))) {
        out.write(release.encode());
      }
  }

  static JSONObject inspect(Main a) throws Exception {
    return evaluate(a, null);
  }

  static JSONObject merge(Main a, JSONObject q) throws Exception {
    return evaluate(a, q == null ? new JSONObject() : q);
  }

  private static JSONObject evaluate(Main a, JSONObject q) throws Exception {
    Versions v = a.versions;
    JSONObject live = v.live, draft = v.draft;
    if (!EnvironmentStore.same(live, draft))
      return new JSONObject().put("status", pending(v) ? "staged" : "pendingDraft")
          .put("changed", v.changes());
    if (AppIdentity.VIVY.equals(a.getPackageName())) {
      Release current = parent(a);
      if (current == null) return new JSONObject().put("status", "unknownBase");
      return new JSONObject().put("status", "current").put("upstreamBuild", current.build);
    }
    Release incoming;
    try {
      incoming = installed(a);
    } catch (Exception unavailable) {
      return new JSONObject().put("status", "unavailable");
    }
    if (q != null && q.has("expectedUpstream") && !incoming.id.equals(q.getString("expectedUpstream")))
      return new JSONObject().put("status", "stale");
    Release base = parent(a);
    if (base == null)
      return new JSONObject().put("status", "unknownBase").put("upstreamBuild", incoming.build);
    Plan plan = new Plan(base, live, incoming, q);
    if (q == null || !"available".equals(plan.result.getString("status"))) return plan.result;
    String encoded = plan.source.toString();
    if (plan.source.length() > Versions.MAX_FILES || encoded.getBytes(StandardCharsets.UTF_8).length > Versions.MAX_BYTES)
      throw new IOException("Workspace limit reached");
    byte[] bytes = incoming.encode();
    v.db.beginTransaction();
    try {
      if (live != v.live || draft != v.draft || !Long.toString(v.id).equals(v.get("active", "")))
        throw new IOException("Working tree changed");
      v.put("draft", encoded);
      v.db.execSQL("INSERT OR REPLACE INTO upstream_bases VALUES(?,?)", new Object[]{incoming.id, bytes});
      v.db.execSQL("INSERT OR REPLACE INTO upstream_drafts VALUES(?,?)", new Object[]{draft(v), incoming.id});
      v.db.setTransactionSuccessful();
    } finally {
      v.db.endTransaction();
    }
    v.draft = plan.source;
    return plan.result.put("status", "merged");
  }

  static final class Plan {
    final JSONObject result = new JSONObject();
    JSONObject source;

    Plan(Release parent, JSONObject live, Release upstream, JSONObject q) throws Exception {
      result.put("baseBuild", parent.build).put("upstreamBuild", upstream.build)
          .put("base", parent.id).put("upstream", upstream.id);
      if (parent.id.equals(upstream.id) || upstream.build < parent.build) {
        result.put("status", parent.id.equals(upstream.id) ? "current" : "older");
        return;
      }
      String token = EnvironmentStore.hash(parent.id + digest(live) + upstream.id);
      ThreeWay merge = new ThreeWay(parent.source, live, upstream.source);
      source = merge.source;
      JSONArray conflicts = merge.conflicts;
      result.put("fingerprint", token).put("conflicts", conflicts);
      JSONObject resolutions = q == null ? null : q.optJSONObject("resolutions");
      if (q != null && (resolutions != null || q.has("fingerprint"))
          && !token.equals(q.optString("fingerprint"))) {
        result.put("status", "stale");
        return;
      }
      if (conflicts.length() > 0) {
        if (resolutions == null || resolutions.length() != conflicts.length()) {
          result.put("status", "conflict");
          return;
        }
        for (int i = 0; i < conflicts.length(); i++) {
          String path = conflicts.getJSONObject(i).getString("path");
          String choice = resolutions.optString(path);
          if ("upstream".equals(choice)) source.put(path, upstream.source.opt(path));
          else if (!"local".equals(choice) || !Versions.editable(path)) {
            result.put("status", "conflict");
            return;
          }
        }
      }
      TreeSet<String> paths = new TreeSet<>();
      source.keys().forEachRemaining(paths::add);
      live.keys().forEachRemaining(paths::add);
      JSONArray changed = new JSONArray();
      for (String path : paths) if (!Objects.equals(source.opt(path), live.opt(path))) changed.put(path);
      result.put("changed", changed).put("status", changed.length() == 0 ? "current" : "available");
    }
  }
}
