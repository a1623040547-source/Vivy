package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

// SQLite owns the user-facing version numbers and task pointers. All source,
// ancestry and merge inputs live in the private /vivy Git repository.
final class EnvironmentStore {
  final SQLiteDatabase db;
  static final String PREFIX = "rev:";
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  final LocalHistory history;
  private final Map<String,String> aliases=new HashMap<>();
  private final Map<String,JSONObject> cached=new LinkedHashMap<String,JSONObject>(8,0.75f,true) {
    protected boolean removeEldestEntry(Map.Entry<String,JSONObject> e) { return size()>3; }
  };

  EnvironmentStore(SQLiteDatabase db, LocalHistory history) throws Exception {
    this.history=history;
    this.db = db;
    db.beginTransaction();
    try {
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
      TurnStore.open(db);
      migrate();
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

  // A single source file can exceed Android's CursorWindow even if the
  // workspace fits its budget. Chunk bytes, not character offsets.
  private String largeFile(String hash,int size) throws IOException {
    ByteArrayOutputStream data=new ByteArrayOutputStream(size);
    while (data.size()<size) {
      try (Cursor c=db.rawQuery("SELECT substr(CAST(bytes AS BLOB),?,262144) FROM objects WHERE hash=?",
          new String[]{Integer.toString(data.size()+1),hash})) {
        if (!c.moveToFirst()) throw new IOException("Missing legacy file");
        byte[] part=c.getBlob(0);
        if (part.length==0) throw new IOException("Incomplete legacy file");
        data.write(part);
      }
    }
    return data.toString("UTF-8");
  }

  // Old 64-character ids also occur inside serialized tasks. Preserve these ids
  // as Git refs instead of rewriting chats, pending merges and installation receipts.
  // Fixed import dates make retry after a SQLite rollback produce identical commits.
  private void migrate() throws Exception {
    try (Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='revisions'"
        +" AND NOT EXISTS (SELECT 1 FROM kv WHERE k='git.imported')",null)) {
      if (!c.moveToFirst()) return;
    }
    try (Cursor revisions=db.rawQuery("SELECT id,parent,merged FROM revisions ORDER BY rowid",null)) {
      if (!revisions.moveToFirst()) return;
      try (LocalHistory.Import batch=history.new Import()) {
        try (Cursor c=db.rawQuery("SELECT hash,length(CAST(bytes AS BLOB)),"
            +"CASE WHEN length(CAST(bytes AS BLOB))<=262144 THEN bytes END "
            +"FROM objects WHERE hash IN (SELECT hash FROM entries)",null)) {
          while (c.moveToNext()) {
            String key=c.getString(0), value=c.isNull(2) ? largeFile(key,c.getInt(1)) : c.getString(2);
            if (!key.equals(hash(value))) throw new IOException("Legacy object integrity check failed");
            batch.blob(key,value);
          }
        }
        do {
          String id=revisions.getString(0), parent=revisions.getString(1), merged=revisions.getString(2);
          SortedMap<String,String> files=new TreeMap<>();
          try (Cursor c=db.rawQuery("SELECT path,hash FROM entries WHERE rev=?",new String[]{id})) {
            while (c.moveToNext()) files.put(c.getString(0),c.getString(1));
          }
          if (!id.equals(hash(key(files,parent,merged))))
            throw new IOException("Legacy revision integrity check failed");
          batch.snapshot(id,files,parent,merged,0L);
        } while (revisions.moveToNext());
        aliases.putAll(batch.finish());
      }
    }
    // Retain legacy tables untouched for recovery. No new source is written to them.
    db.execSQL("INSERT INTO kv VALUES('git.imported','1')");
  }

  synchronized String resolve(String id) throws Exception {
    if (id.isEmpty() || id.matches("[0-9a-f]{40}")) return id;
    if (!id.matches("[0-9a-f]{64}")) throw new IOException("Invalid workspace reference");
    String oid=aliases.get(id);
    if (oid==null) {
      oid=history.head("snapshots/"+id);
      if (oid.isEmpty()) throw new IOException("Workspace revision unavailable");
      aliases.put(id,oid);
    }
    return oid;
  }

  synchronized String commit(JSONObject src,String parent,String merged) throws Exception {
    if (!db.inTransaction()) throw new IllegalStateException("Revision requires transaction");
    String left=resolve(parent), right=resolve(merged);
    SortedMap<String,String> files=index(src);
    String name=hash(key(files,left,right));
    String id=aliases.get(name);
    if (id==null) id=history.head("snapshots/"+name);
    if (id.isEmpty()) {
      try (LocalHistory.Import batch=history.new Import()) {
        Set<String> written=new HashSet<>();
        for (Map.Entry<String,String> file:files.entrySet())
          if (written.add(file.getValue())) batch.blob(file.getValue(),src.getString(file.getKey()));
        batch.snapshot(name,files,left,right,System.currentTimeMillis()/1000);
        id=batch.finish().get(name);
      }
    }
    aliases.put(name,id);
    cached.put(id,copy(src));
    return id;
  }

  // A caller may edit its own map. Immutable strings can be shared safely.
  static JSONObject copy(JSONObject source) throws JSONException {
    JSONObject result=new JSONObject();
    for (Iterator<String> it=source.keys();it.hasNext();) {
      String key=it.next();
      result.put(key,source.getString(key));
    }
    return result;
  }

  synchronized JSONObject read(String id) throws Exception {
    String oid=resolve(id);
    JSONObject src=cached.get(oid);
    if (src==null) {
      src=history.read(oid);
      cached.put(oid,src);
    }
    return copy(src);
  }
}
