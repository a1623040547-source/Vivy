package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

// Persistent identity is a revision, never an Activity, a worker or a mutable chat id.
// A revision hashes the ordered parents and sorted path/content hashes. Each file is
// stored once. A working copy is a replaceable reference, not another installed version.
final class EnvironmentStore {
  final SQLiteDatabase db;
  static final String PREFIX = "rev:";
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  EnvironmentStore(SQLiteDatabase db) throws Exception {
    this.db = db;
    db.beginTransaction();
    try {
      db.execSQL("CREATE TABLE IF NOT EXISTS objects(hash TEXT PRIMARY KEY, bytes TEXT NOT NULL)");
      db.execSQL(
          "CREATE TABLE IF NOT EXISTS revisions(id TEXT PRIMARY KEY, parent TEXT, merged TEXT)");
      db.execSQL(
          "CREATE TABLE IF NOT EXISTS entries(rev TEXT,path TEXT,hash TEXT NOT NULL,PRIMARY"
              + " KEY(rev,path))");
      db.execSQL(
          "CREATE TABLE IF NOT EXISTS previews(id TEXT PRIMARY KEY, thread TEXT, seq INTEGER, base"
              + " INTEGER, head TEXT, state TEXT, title TEXT, details TEXT, job TEXT,"
              + " UNIQUE(thread,seq))");
      db.execSQL("CREATE INDEX IF NOT EXISTS preview_head ON previews(head)");
      db.execSQL(
          "CREATE TABLE IF NOT EXISTS releases(version INTEGER PRIMARY KEY, head TEXT, suite"
              + " TEXT)");
      db.execSQL(
          "CREATE TABLE IF NOT EXISTS pending_work(thread TEXT,owner TEXT,base INTEGER,body TEXT"
              + " NOT NULL,PRIMARY KEY(thread,owner))");
      db.execSQL(
          "CREATE TABLE IF NOT EXISTS work_refs(thread TEXT,owner TEXT,head TEXT,PRIMARY"
              + " KEY(thread,owner))");
      db.execSQL(
          "CREATE TRIGGER IF NOT EXISTS delete_work_ref AFTER DELETE ON pending_work BEGIN DELETE"
              + " FROM work_refs WHERE thread=old.thread AND owner=old.owner; END");
      db.execSQL(
          "CREATE TABLE IF NOT EXISTS chat_state(thread TEXT,k TEXT,v TEXT,PRIMARY KEY(thread,k))");
      // Import Build 22 history in one transaction. A failed import retains all old rows.
      List<Long> ids = new ArrayList<>();
      try (Cursor c =
          db.rawQuery("SELECT id FROM versions WHERE source NOT LIKE 'rev:%' ORDER BY id", null)) {
        while (c.moveToNext()) ids.add(c.getLong(0));
      }
      for (long id : ids) {
        try (Cursor c =
            db.rawQuery("SELECT parent,source FROM versions WHERE id=?", new String[] {"" + id})) {
          if (!c.moveToFirst()) throw new IOException("Missing history");
          JSONObject source = new JSONObject(c.getString(1));
          String rev = commit(source, ref(c.getLong(0)), "");
          if (!same(source, read(rev))) throw new IOException("Import mismatch");
          db.execSQL("UPDATE versions SET source=? WHERE id=?", new Object[] {PREFIX + rev, id});
        }
      }
      TurnStore.open(db);
      collect();
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  String ref(long version) throws IOException {
    if (version == 0) return "";
    try (Cursor c =
        db.rawQuery("SELECT source FROM versions WHERE id=?", new String[] {"" + version})) {
      if (!c.moveToFirst() || !c.getString(0).startsWith(PREFIX))
        throw new IOException("Base version not found");
      return c.getString(0).substring(PREFIX.length());
    }
  }

  static String hash(String text) throws Exception {
    byte[] bytes =
        MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    char[] result = new char[bytes.length * 2];
    int i = 0;
    for (byte b : bytes) {
      result[i++] = HEX[(b & 255) >>> 4];
      result[i++] = HEX[b & 15];
    }
    return new String(result);
  }

  private static SortedMap<String, String> index(JSONObject src) throws Exception {
    SortedMap<String, String> files = new TreeMap<>();
    for (Iterator<String> it = src.keys(); it.hasNext(); ) {
      String path = it.next();
      files.put(path, hash(src.getString(path)));
    }
    return files;
  }

  static boolean same(JSONObject left, JSONObject right) {
    if (left.length() != right.length()) return false;
    for (Iterator<String> it = left.keys(); it.hasNext(); ) {
      String path = it.next();
      if (!Objects.equals(left.opt(path), right.opt(path))) return false;
    }
    return true;
  }

  private String key(SortedMap<String, String> files, String parent, String merged) {
    return new JSONArray().put(parent).put(merged).put(new JSONObject(files)).toString();
  }

  String commit(JSONObject src, String parent, String merged) throws Exception {
    if (!db.inTransaction()) throw new IllegalStateException("Revision requires transaction");
    SortedMap<String, String> files = index(src);
    String id = hash(key(files, parent, merged));
    if (exists(id)) return id;
    if (!parent.isEmpty() && !exists(parent) || !merged.isEmpty() && !exists(merged))
      throw new IOException("Missing parent");
    db.execSQL("INSERT INTO revisions VALUES(?,?,?)", new Object[] {id, parent, merged});
    for (Map.Entry<String, String> file : files.entrySet()) {
      String path = file.getKey(), h = file.getValue();
      db.execSQL(
          "INSERT OR IGNORE INTO objects VALUES(?,?)", new Object[] {h, src.getString(path)});
      db.execSQL("INSERT INTO entries VALUES(?,?,?)", new Object[] {id, path, h});
    }
    return id;
  }

  boolean exists(String id) {
    try (Cursor c = db.rawQuery("SELECT 1 FROM revisions WHERE id=?", new String[] {id})) {
      return c.moveToFirst();
    }
  }

  JSONObject read(String id) throws Exception {
    String left, right;
    try (Cursor c =
        db.rawQuery("SELECT parent,merged FROM revisions WHERE id=?", new String[] {id})) {
      if (!c.moveToFirst()) throw new IOException("Revision unavailable");
      left = c.getString(0);
      right = c.getString(1);
    }
    JSONObject result = new JSONObject();
    SortedMap<String, String> files = new TreeMap<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT path,bytes FROM entries JOIN objects USING(hash) WHERE rev=?",
            new String[] {id})) {
      while (c.moveToNext()) {
        String path = c.getString(0), body = c.getString(1);
        files.put(path, hash(body));
        result.put(path, body);
      }
    }
    if (!id.equals(hash(key(files, left, right))))
      throw new IOException("Revision integrity check failed");
    return result;
  }

  // Only collect detached, unpublished revisions. Published recovery points and
  // their common ancestors stay pinned. The UI serializes ref changes with GC.
  void collect() {
    if (!db.inTransaction()) throw new IllegalStateException("GC requires transaction");
    db.execSQL("CREATE TEMP TABLE IF NOT EXISTS keep_rev(id TEXT PRIMARY KEY)");
    db.execSQL("DELETE FROM keep_rev");
    db.execSQL(
        "INSERT OR IGNORE INTO keep_rev SELECT substr(source,5) FROM versions UNION SELECT head"
            + " FROM previews WHERE head IS NOT NULL UNION SELECT head FROM work_refs UNION SELECT"
            + " head FROM turn_runs WHERE head IS NOT NULL UNION SELECT branch FROM turn_runs"
            + " WHERE branch IS NOT NULL UNION SELECT"
            + " substr(v,5) FROM kv WHERE k='draft' AND v LIKE 'rev:%' UNION SELECT substr(v,5)"
            + " FROM chat_state WHERE k='draft' AND v LIKE 'rev:%'");
    // A conflict can be paused before any edits. Its draft then equals
    // the active tree but its other parent is still needed for resolution.
    try (Cursor c =
        db.rawQuery(
            "SELECT v FROM kv WHERE k IN ('dialogue','task') UNION ALL SELECT v FROM chat_state"
                + " WHERE k IN ('dialogue','task')",
            null)) {
      while (c.moveToNext()) {
        String raw = c.getString(0);
        if (raw == null || !raw.contains("mergeHead")) continue;
        try {
          String right = new JSONObject(raw).optString("mergeHead");
          if (!right.isEmpty())
            db.execSQL("INSERT OR IGNORE INTO keep_rev VALUES(?)", new Object[] {right});
        } catch (JSONException bad) {
          return;
        }
      }
    }
    // Iterative closure also works with Android 9's older SQLite.
    int changed;
    do {
      db.execSQL(
          "INSERT OR IGNORE INTO keep_rev SELECT parent FROM revisions JOIN keep_rev USING(id)"
              + " WHERE parent<>'' UNION SELECT merged FROM revisions JOIN keep_rev USING(id) WHERE"
              + " merged<>''");
      changed = (int) android.database.DatabaseUtils.longForQuery(db, "SELECT changes()", null);
    } while (changed > 0);
    db.execSQL("DELETE FROM revisions WHERE id NOT IN (SELECT id FROM keep_rev)");
    db.execSQL("DELETE FROM entries WHERE rev NOT IN (SELECT id FROM revisions)");
    db.execSQL("DELETE FROM objects WHERE hash NOT IN (SELECT hash FROM entries)");
  }
}
