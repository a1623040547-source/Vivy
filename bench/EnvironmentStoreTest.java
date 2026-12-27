package app.vivy.android;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import org.json.*;

public final class EnvironmentStoreTest {
  static void check(boolean ok) { if (!ok) throw new AssertionError(); }
  static long now() { return System.nanoTime()/1000000; }
  // Frozen pre-Git format, including the exact ordered JSON used by older APKs.
  static String legacy(SQLiteDatabase db,JSONObject source,String parent,String merged) throws Exception {
    SortedMap<String,String> files=new TreeMap<>();
    for(String key:(Iterable<String>)source::keys) {
      String value=source.getString(key), hash=EnvironmentStore.hash(value);
      db.execSQL("INSERT OR IGNORE INTO objects VALUES(?,?)",new Object[]{hash,value});
      files.put(key,hash);
    }
    String id=EnvironmentStore.hash(new JSONArray().put(parent).put(merged).put(new JSONObject(files)).toString());
    db.execSQL("INSERT INTO revisions VALUES(?,?,?)",new Object[]{id,parent,merged});
    for(Map.Entry<String,String> file:files.entrySet())
      db.execSQL("INSERT INTO entries VALUES(?,?,?)",new Object[]{id,file.getKey(),file.getValue()});
    return id;
  }

  public static void main(String[] args) throws Exception {
    File root=new File(args[0]), git=new File(args[1]);
    LocalHistory h=new LocalHistory(root,git,"/vivy");
    SQLiteDatabase db=SQLiteDatabase.openOrCreateDatabase(new File(root,"versions"),null);
    db.execSQL("CREATE TABLE versions(id INTEGER PRIMARY KEY,source TEXT)");
    db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY,v TEXT)");
    JSONObject src=new JSONObject(new String(Files.readAllBytes(new File(args[2]).toPath()),"UTF-8"));
    db.execSQL("CREATE TABLE objects(hash TEXT PRIMARY KEY, bytes TEXT NOT NULL)");
    db.execSQL("CREATE TABLE revisions(id TEXT PRIMARY KEY, parent TEXT, merged TEXT)");
    db.execSQL("CREATE TABLE entries(rev TEXT,path TEXT,hash TEXT NOT NULL,PRIMARY KEY(rev,path))");
    JSONObject original=EnvironmentStore.copy(src);
    db.beginTransaction();
    String a=legacy(db,src,"","");
    db.execSQL("INSERT INTO versions VALUES(1,?)",new Object[]{"rev:"+a});
    String b=legacy(db,src.put("中文 file","line 1\nsecond\nlast\n"),a,"");
    String c=legacy(db,src.put("image","base64:AQIDAA=="),a,"");
    String e=legacy(db,src.put("中文 file","line 1\nsecond\nLAST\n"),b,c);
    db.execSQL("INSERT INTO kv VALUES('draft',?)",new Object[]{"rev:"+e});
    db.setTransactionSuccessful();
    db.endTransaction();
    db.execSQL("UPDATE objects SET bytes='bad' WHERE bytes='base64:AQIDAA=='");
    try { new EnvironmentStore(db,h); throw new AssertionError(); } catch(IOException expected) {}
    check(android.database.DatabaseUtils.longForQuery(db,"SELECT count(*) FROM kv WHERE k='git.imported'",null)==0);
    db.execSQL("UPDATE objects SET bytes='base64:AQIDAA==' WHERE hash=?",
        new Object[]{EnvironmentStore.hash("base64:AQIDAA==")});
    long t=now();
    EnvironmentStore s=new EnvironmentStore(db,h);
    long migrated=now();
    check(EnvironmentStore.same(src,s.read(e)));
    check(EnvironmentStore.same(original,s.read(s.ref(1))));
    check(s.read(c).getString("image").equals("base64:AQIDAA=="));
    System.out.println(root+" migrated="+(migrated-t)+" read3="+(now()-migrated));
    db.execSQL("DELETE FROM kv WHERE k='git.imported'");
    check(new EnvironmentStore(db,h).resolve(e).equals(s.resolve(e)));
    src.put("test","xyz");
    db.beginTransaction();
    t=now();
    String next=s.commit(src,e,"");
    db.setTransactionSuccessful();
    db.endTransaction();
    System.out.println("commit="+(now()-t)+" "+next);
    s=new EnvironmentStore(db,h);
    long start=now();
    check(EnvironmentStore.same(src,s.read(next)));
    long repeated=now();
    for(int i=0;i<100;i++) check(s.read(next).getString("test").equals("xyz"));
    System.out.println("cold="+(repeated-start)+" cached100="+(now()-repeated));
    check(android.database.DatabaseUtils.longForQuery(db,"SELECT count(*) FROM revisions",null)==4);
    s.read(next).put("test","mutated");
    check(s.read(next).getString("test").equals("xyz"));
    db.close();
    SQLiteDatabase fresh=SQLiteDatabase.create(null);
    fresh.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY,v TEXT)");
    new EnvironmentStore(fresh,h);
    check(android.database.DatabaseUtils.longForQuery(fresh,
        "SELECT count(*) FROM sqlite_master WHERE name IN ('objects','entries','revisions')",null)==0);
    fresh.close();
  }
}
