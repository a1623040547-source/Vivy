package app.vivy.android;

import java.io.*;
import java.security.*;
import java.util.*;
import javax.crypto.KeyGenerator;
import org.json.JSONObject;

/** Test provider and preference stores survive a simulated process loss independently. */
public final class FolderRecoveryTest {
  static void check(boolean ok){if(!ok)throw new AssertionError();}
  static final Uri A=new Uri("a"), B=new Uri("b");
  static void workspace(Context c,boolean connect) {
    var p=c.getSharedPreferences("shared.space",0);
    if(connect){
      int added=FolderGrants.begin(c,A);
      p.edit().putString("tree","a").putInt("workspaceGrantFlags",added).apply();
      FolderGrants.finish(c,A,0);
    }else{
      int owned=p.getInt("workspaceGrantFlags",3);
      p.edit().remove("tree").apply();
      FolderGrants.release(c,A,owned);
    }
  }
  static void bind(Gateway g,Uri tree)throws Exception {
    ConnectionFolder.bind(g,tree,null,ConnectionFolder.inspect(g,tree));
  }
  static void grants(boolean workspaceFirst,int original)throws Exception{
    Context c=new Context();
    c.resolver.flags.put(A,original);
    Gateway g=new Gateway(c);
    if(workspaceFirst)workspace(c,true);
    bind(g,A);
    if(!workspaceFirst)workspace(c,true);
    if(workspaceFirst)workspace(c,false); else bind(g,B);
    check(c.resolver.flags.get(A)==3);
    c.restart();
    if(workspaceFirst)bind(g,B); else workspace(c,false);
    check(c.resolver.flags.get(A)==original && c.resolver.flags.get(B)==3);
  }
  static void overlap()throws Exception{
    Context c=new Context();
    Gateway g=new Gateway(c);
    workspace(c,true);
    int acquired=FolderGrants.begin(c,A);
    workspace(c,false);
    check(c.resolver.flags.get(A)==3);
    bind(g,A);
    FolderGrants.finish(c,A,acquired);
    c.restart();
    check(c.resolver.flags.get(A)==3);
    bind(g,B);
    check(c.resolver.flags.get(A)==0);
  }
  static void crash(boolean before,boolean tamper)throws Exception{
    Context c=new Context();
    Gateway g=new Gateway(c);
    ConnectionFolder.restore(c);
    check(c.resolver.queries==0);
    bind(g,A);
    String old=g.seal(new JSONObject().put("url","https://provider.invalid/v1/responses")
        .put("model","fixture").put("token","synthetic"));
    ConnectionFolder.store(g,"",old,true,null);
    old=g.defaultRevision();
    String next=g.seal(g.open(old).put("model","edited"));
    var vault=c.getSharedPreferences("vault",0);
    if(before)c.resolver.killBeforeRename=true; else vault.failCache=true;
    try{ConnectionFolder.store(g,old,next);throw new AssertionError();}
    catch(IOException | ProcessLost expected){}
    c.restart();
    check(vault.contains("pendingConnection"));
    c.resolver.deniedTree=A;
    try{ConnectionFolder.inspect(g,A);throw new AssertionError();}catch(SecurityException expected){}
    check(vault.contains("pendingConnection"));
    c.resolver.deniedTree=null;
    if(tamper)c.resolver.files.get("a/VivyConnection-3.vcy")[50]^=1;
    ConnectionFolder.restore(c);
    check(!vault.contains("pendingConnection"));
    check(g.defaultRevision().equals(before||tamper?old:next));
    if(tamper){
      try{ConnectionFolder.alternatives(g);throw new AssertionError();}catch(IOException expected){}
    }else ConnectionFolder.verify(g,g.open(g.defaultRevision()));
    int queries=c.resolver.queries;
    c.restart();
    ConnectionFolder.restore(c);
    check(queries==c.resolver.queries);
  }
  static void abandon(boolean stale)throws Exception {
    Context c=new Context();
    Gateway g=new Gateway(c);
    bind(g,A);
    c.resolver.flags.put(B,1);
    var vault=c.getSharedPreferences("vault",0);
    vault.failCache=true;
    try{bind(g,B);throw new AssertionError();}catch(IOException expected){}
    c.restart();
    c.resolver.deniedTree=B;
    ConnectionFolder.restore(c);
    try{ConnectionFolder.alternatives(g);throw new AssertionError();}catch(SecurityException expected){}
    try{ConnectionFolder.inspect(g,new Uri("third"));throw new AssertionError();}catch(SecurityException expected){}
    var selection=ConnectionFolder.inspect(g,A);
    check(vault.contains("pendingConnection") && c.resolver.flags.get(B)==3);
    if(stale){
      c.resolver.files.get("a/VivyConnection-1.vcy")[50]^=1;
      try{ConnectionFolder.bind(g,A,null,selection);throw new AssertionError();}catch(IOException expected){}
      try{ConnectionFolder.inspect(g,A);throw new AssertionError();}catch(IOException expected){}
      check(vault.contains("pendingConnection") && c.resolver.flags.get(B)==3);
      return;
    }
    byte[] copy=c.resolver.files.get("b/VivyConnection-1.vcy").clone();
    ConnectionFolder.bind(g,A,null,selection);
    check(!vault.contains("pendingConnection") && c.resolver.flags.get(B)==1);
    check(c.resolver.flags.get(A)==3 && ConnectionFolder.alternatives(g).isEmpty());
    c.restart();
    c.resolver.deniedTree=null;
    ConnectionFolder.restore(c);
    check(vault.getString("tree","").equals("a"));
    check(Arrays.equals(copy,c.resolver.files.get("b/VivyConnection-1.vcy")));
    try{ConnectionFolder.bind(g,A,null,selection);throw new AssertionError();}catch(IOException expected){}
  }
  static void keepChat()throws Exception {
    Context c=new Context();
    Gateway g=new Gateway(c);
    String cfg=g.seal(new JSONObject().put("url","https://test.invalid/v1/responses")
        .put("model","original").put("token","synthetic").put("imageModel","old"));
    ConnectionFolder.store(g,"",cfg,true,null);
    String original=g.defaultRevision();
    String extra=g.seal(g.open(original).put("model","new").put("imageProvider","").put("imageModel",""));
    ConnectionFolder.store(g,original,extra,true,null,true);
    c.restart();
    check(original.equals(g.defaultRevision()) && ConnectionFolder.alternatives(g).size()==1);
    String id=ConnectionFolder.alternatives(g).keySet().iterator().next();
    ConnectionFolder.setImageRoute(g,original,id,"fixture-v2");
    c.restart();
    check("original".equals(g.open(g.defaultRevision()).getString("model")));
    check(id.equals(ConnectionFolder.imageRoutes(g,g.defaultRevision()).getString("selected")));
    check("fixture-v2".equals(ConnectionFolder.imageRoutes(g,g.defaultRevision()).getString("model")));
    try {ConnectionFolder.store(g,original,extra,true,null,true);throw new AssertionError();}
    catch(IOException expected){}
  }
  static void first(boolean cancel,boolean damaged)throws Exception {
    Context c=new Context();
    Gateway g=new Gateway(c);
    String cfg=g.seal(new JSONObject().put("url","https://test.invalid/v1/responses")
        .put("model","fixture").put("token","synthetic"));
    ConnectionFolder.store(g,"",cfg,true,null);
    ConnectionFolder.store(g,g.defaultRevision(),g.seal(g.open(cfg).put("model","second")),true,null);
    String old=g.defaultRevision();
    var vault=c.getSharedPreferences("vault",0);
    c.resolver.flags.put(B,1);
    vault.failCache=true;
    try{bind(g,B);throw new AssertionError();}catch(IOException expected){}
    c.restart();
    c.resolver.deniedTree=B;
    ConnectionFolder.restore(c);
    var selection=ConnectionFolder.inspect(g,A);
    check(selection.replacing && vault.contains("pendingConnection") && !g.folderEnabled());
    check(old.equals(g.defaultRevision()) && ConnectionFolder.alternatives(g).size()==1);
    ConnectionFolder.verify(g,g.open(old));
    try{ConnectionFolder.verify(g,g.open(cfg));throw new AssertionError();}catch(ModelFailure expected){}
    try{ConnectionFolder.store(g,old,cfg);throw new AssertionError();}catch(ModelFailure expected){}
    if(damaged) {
      vault.edit().putString("localBook","unreadable").commit();
      try{ConnectionFolder.verify(g,g.open(old));throw new AssertionError();}catch(ModelFailure expected){}
      try{ConnectionFolder.bind(g,A,null,selection);throw new AssertionError();}catch(IOException expected){}
      check(vault.contains("pendingConnection") && c.resolver.flags.get(B)==3);
      return;
    }
    byte[] saved=c.resolver.files.get("b/VivyConnection-1.vcy").clone();
    if(cancel){
      try{ConnectionFolder.bind(g,new Uri("other"),null,selection);throw new AssertionError();}catch(IOException expected){}
      check(vault.contains("pendingConnection"));
      ConnectionFolder.bind(g,A,null,selection);
      check(c.resolver.flags.get(B)==1);
    }
    c.resolver.deniedTree=null;
    c.restart();
    ConnectionFolder.restore(c);
    check(!vault.contains("pendingConnection") && vault.getString("tree","").equals(cancel?"a":"b"));
    check(Arrays.equals(saved,c.resolver.files.get("b/VivyConnection-1.vcy")));
    check(ConnectionFolder.alternatives(g).size()==1);
    ConnectionFolder.verify(g,g.open(old));
    try{ConnectionFolder.bind(g,A,null,selection);throw new AssertionError();}catch(IOException expected){}
  }
  static void migrate()throws Exception {
    Context c=new Context();
    Gateway g=new Gateway(c);
    bind(g,A);
    c.resolver.abortRename=true;
    try{bind(g,B);throw new AssertionError();}catch(IOException expected){}
    check(c.resolver.flags.get(A)==3 && c.resolver.flags.get(B)==0);
    c.resolver.abortRename=false;
    byte[] saved=c.resolver.files.get("a/VivyConnection-1.vcy").clone();
    var vault=c.getSharedPreferences("vault",0);
    vault.failCache=true;
    try{bind(g,B);throw new AssertionError();}catch(IOException expected){}
    c.restart();
    c.resolver.denied=true;
    ConnectionFolder.restore(c);
    check(vault.contains("pendingConnection") && vault.getString("tree","").equals("a"));
    c.resolver.denied=false;
    check(c.resolver.flags.get(A)==3 && c.resolver.flags.get(B)==3);
    ConnectionFolder.restore(c);
    check(vault.getString("tree","").equals("b") && c.resolver.flags.get(A)==0);
    check(Arrays.equals(saved,c.resolver.files.get("a/VivyConnection-1.vcy")));
    check(ConnectionFolder.alternatives(g).isEmpty());
  }
  public static void main(String[] args)throws Exception{
    keepChat();
    for(int prior=0;prior<=3;prior++){grants(true,prior);grants(false,prior);}
    first(false,false);first(true,false);first(true,true);
    overlap();crash(true,false);crash(false,false);crash(false,true);migrate();abandon(false);abandon(true);
    System.out.println("Folder recovery passed: both owners, partial grants, rename, cache loss, substitution, migration and repeated startup");
  }
}

class Context {
  final ContentResolver resolver=new ContentResolver();
  final Map<String,SharedPreferences> stores=new HashMap<>();
  ContentResolver getContentResolver(){return resolver;}
  SharedPreferences getSharedPreferences(String key,int mode){return stores.computeIfAbsent(key,k->new SharedPreferences());}
  void restart(){for(var p:stores.values())p.live=new HashMap<>(p.disk);}
}
class SharedPreferences {
  Map<String,Object> live=new HashMap<>(),disk=new HashMap<>();
  boolean failCache;
  boolean contains(String k){return live.containsKey(k);}
  String getString(String k,String fallback){return (String)live.getOrDefault(k,fallback);}
  int getInt(String k,int fallback){return (int)live.getOrDefault(k,fallback);}
  Editor edit(){return new Editor();}
  class Editor {
    Map<String,Object> edits=new HashMap<>();
    Editor putString(String k,String v){edits.put(k,v);return this;}
    Editor putInt(String k,int v){edits.put(k,v);return this;}
    Editor putLong(String k,long v){edits.put(k,v);return this;}
    Editor remove(String k){return putString(k,null);}
    void apply(){commit();}
    boolean commit(){
      edits.forEach((k,v)->{if(v==null)live.remove(k);else live.put(k,v);});
      if(failCache && edits.containsKey("verified")){failCache=false;return false;}
      disk=new HashMap<>(live);
      return true;
    }
  }
}
class Gateway {
  final Context context;
  final SharedPreferences prefs;
  Gateway(Context c){context=c;prefs=c.getSharedPreferences("vault",0);}
  static Key key;
  static Key folderKey(boolean create)throws Exception {
    if(key==null && create)key=KeyGenerator.getInstance("AES").generateKey();
    return key;
  }
  static String encode(byte[] b){return java.util.Base64.getEncoder().encodeToString(b);}
  static String hash(byte[] b)throws Exception{return encode(MessageDigest.getInstance("SHA-256").digest(b));}
  long epoch(){return (long)prefs.live.getOrDefault("disconnectEpoch",0L);}
  boolean folderEnabled(){return prefs.contains("tree");}
  String modelRevision(){return defaultRevision();}
  String defaultRevision(){return prefs.getString("model","");}
  String seal(JSONObject obj)throws Exception{return encode(new ConnectionRecord(false).seal(folderKey(true),1,obj));}
  JSONObject open(String s)throws Exception{
    byte[] bytes=Base64.decode(s,0);
    return new ConnectionRecord(bytes,1).open(key,bytes);
  }
}
class Base64 {static byte[] decode(String v,int flags){return java.util.Base64.getDecoder().decode(v);}}
class Intent {static final int FLAG_GRANT_READ_URI_PERMISSION=1,FLAG_GRANT_WRITE_URI_PERMISSION=2;}
record Uri(String value) {
  static Uri parse(String s){return new Uri(s);}
  public String toString(){return value;}
}
record UriPermission(Uri getUri,int flags) {
  boolean isReadPermission(){return (flags&1)!=0;}
  boolean isWritePermission(){return (flags&2)!=0;}
}
class Document {static String COLUMN_DOCUMENT_ID="id",COLUMN_DISPLAY_NAME="name";}
class ProcessLost extends Error {}
class ContentResolver {
  int queries; boolean denied; Uri deniedTree;
  boolean abortRename,killBeforeRename;
  Map<Uri,Integer> flags=new HashMap<>();
  Map<String,byte[]> files=new HashMap<>();
  List<UriPermission> getPersistedUriPermissions(){
    List<UriPermission> out=new ArrayList<>();
    flags.forEach((k,v)->out.add(new UriPermission(k,v)));
    return out;
  }
  void takePersistableUriPermission(Uri uri,int bits){flags.merge(uri,bits,(a,b)->a|b);}
  void releasePersistableUriPermission(Uri uri,int bits){flags.compute(uri,(k,v)->v&~bits);}
  InputStream openInputStream(Uri uri){return new ByteArrayInputStream(files.get(uri.toString()));}
  OutputStream openOutputStream(Uri uri,String mode){return new ByteArrayOutputStream(){
    public void close(){files.put(uri.toString(),toByteArray());}
  };}
  Cursor query(Uri uri,String[] columns,String x,String y,String z){
    queries++;
    if(denied || uri.equals(deniedTree))throw new SecurityException();
    return new Cursor(files.keySet().stream().filter(k->k.startsWith(uri+"/")).iterator());
  }
  static class Cursor implements AutoCloseable {
    Iterator<String> it;String entry;
    Cursor(Iterator<String> it){this.it=it;}
    boolean moveToNext(){if(!it.hasNext())return false;entry=it.next();return true;}
    String getString(int i){return i==0?entry:entry.split("/")[1];}
    public void close(){}
  }
}
class DocumentsContract {
  static String getTreeDocumentId(Uri tree){return tree.toString();}
  static Uri buildDocumentUriUsingTree(Uri tree,String id){return new Uri(id);}
  static Uri buildChildDocumentsUriUsingTree(Uri tree,String id){return tree;}
  static Uri createDocument(ContentResolver r,Uri root,String type,String name){return new Uri(root+"/"+name);}
  static void deleteDocument(ContentResolver r,Uri u){r.files.remove(u.toString());}
  static Uri renameDocument(ContentResolver r,Uri u,String name)throws IOException{
    if(r.killBeforeRename)throw new ProcessLost();
    if(r.abortRename)throw new IOException();
    Uri next=new Uri(u.toString().split("/")[0]+"/"+name);
    r.files.put(next.toString(),r.files.remove(u.toString()));
    return next;
  }
}
