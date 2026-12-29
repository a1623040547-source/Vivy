package app.vivy.android;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Base64;
import java.io.*;
import java.security.Key;
import java.util.*;
import javax.crypto.spec.*;
import org.json.JSONObject;

/** An authenticated collection with one selected connection in a user-selected tree. */
final class ConnectionFolder {
  private static final int MAX = 131072;
  private static final String PREFIX = "VivyConnection-";
  private final Gateway gateway;
  private final SharedPreferences prefs;
  private final ContentResolver resolver;
  private final Uri tree;
  private final Uri root;
  private Uri file;
  private long generation;
  private byte[] record;
  private Key key;
  private ConnectionRecord format;
  enum Protection { NEW, DEVICE, PASSPHRASE, LOCKED }

  private ConnectionFolder(Gateway g, Uri uri) throws Exception {
    gateway = g;
    prefs = g.context.getSharedPreferences("vault",0);
    resolver = g.context.getContentResolver();
    tree = uri;
    String id = DocumentsContract.getTreeDocumentId(tree);
    root = DocumentsContract.buildDocumentUriUsingTree(tree,id);
    Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,id);
    try (var cursor = resolver.query(children,new String[]{Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME},null,null,null)) {
      if (cursor == null) throw new IOException();
      while (cursor.moveToNext()) {
        String name = cursor.getString(1);
        if (name == null || !name.matches("VivyConnection-[1-9][0-9]{0,17}[.]vcy")) continue;
        long seq = Long.parseLong(name.substring(PREFIX.length(), name.length()-4));
        if (seq > generation) {
          generation = seq;
          file = DocumentsContract.buildDocumentUriUsingTree(tree,cursor.getString(0));
        }
      }
    }
    if (file != null) {
      record = read(file);
      format = new ConnectionRecord(record,generation);
    }
  }

  private byte[] read(Uri uri) throws Exception {
    try (InputStream in = resolver.openInputStream(uri)) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[4096];
      for (int n; (n=in.read(buf))!=-1;) {
        if (out.size()+n>MAX) throw new IOException();
        out.write(buf,0,n);
      }
      return out.toByteArray();
    }
  }

  private JSONObject decode() throws Exception { return format.open(key,record); }

  // Write a sibling, verify its bytes, then publish. Never truncate the last readable record.
  private void publish(JSONObject value) throws Exception {
    long next = Math.addExact(generation,1);
    byte[] bytes = format.seal(key,next,value);
    if (bytes.length>MAX) throw new IOException();
    Uri temp = DocumentsContract.createDocument(resolver,root,"application/octet-stream",
        PREFIX+UUID.randomUUID()+".tmp");
    if (temp==null) throw new IOException();
    try {
      try(OutputStream out=resolver.openOutputStream(temp,"w")) { out.write(bytes); }
      if(!Arrays.equals(bytes,read(temp))) throw new IOException();
      ConnectionFolder current = new ConnectionFolder(gateway,tree);
      if(!Arrays.equals(record,current.record)) throw new IOException();
      Uri written = DocumentsContract.renameDocument(resolver,temp,PREFIX+next+".vcy");
      if(written==null) throw new IOException();
      temp=null;
      if(!Arrays.equals(bytes,new ConnectionFolder(gateway,tree).record)) throw new IOException();
      record=bytes;
    } finally {
      if(temp!=null) DocumentsContract.deleteDocument(resolver,temp);
    }
  }

  // Keep the preceding encrypted revision until both the read-back and cache commit succeed.
  private void retirePrevious() {
    if (file != null) {
      try { DocumentsContract.deleteDocument(resolver,file); }
      catch (Exception ignored) {}
    }
  }

  static final class Selection {
    final Protection mode;
    private final String source, destination;
    final boolean migrating;

    Selection(ConnectionFolder target, Protection mode) throws Exception {
      this.mode=mode;
      source=target.prefs.getString("tree","");
      destination=target.record==null?"":Gateway.hash(target.record);
      migrating=mode==Protection.NEW && !source.isEmpty();
    }
  }

  static synchronized Selection inspect(Gateway g, Uri uri) throws Exception {
    ConnectionFolder target=new ConnectionFolder(g,uri);
    Selection selected=new Selection(target,protection(target));
    if(selected.migrating) current(g).decode(); // Never offer to copy an inaccessible folder.
    return selected;
  }

  private static Protection protection(ConnectionFolder folder) {
    if(folder.file==null)return Protection.NEW;
    if(folder.format.portable)return Protection.PASSPHRASE;
    try {
      folder.key=Gateway.folderKey(false);
      folder.decode();
      return Protection.DEVICE;
    } catch(Exception invalid) { return Protection.LOCKED; }
  }

  static synchronized boolean bind(Gateway g, Uri uri, char[] password, Selection selection) throws Exception {
    ConnectionFolder folder = new ConnectionFolder(g,uri);
    Protection expected=selection.mode;
    String previous=folder.prefs.getString("tree","");
    if(!selection.source.equals(previous) ||
        !selection.destination.equals(folder.record==null?"":Gateway.hash(folder.record)))throw new IOException();
    boolean create=expected==Protection.NEW;
    if(expected==Protection.LOCKED || create!=(folder.file==null))throw new IOException();
    if(!create && folder.format.portable!=(expected==Protection.PASSPHRASE))throw new IOException();
    boolean addRecovery=expected==Protection.DEVICE && password!=null;
    if((create||addRecovery) && password!=null && password.length<12)throw new IOException();
    if(create)folder.format=new ConnectionRecord(password!=null);
    folder.key=folder.format.portable?folder.format.derive(password):Gateway.folderKey(create);
    String revision=folder.prefs.getString("model","");
    // Read the entire authoritative book, never the active connection cache.
    ConnectionBook book=selection.migrating ? new ConnectionBook(current(g).decode())
        : new ConnectionBook(create?null:folder.decode());
    if(addRecovery){
      folder.format=new ConnectionRecord(true);
      folder.key=folder.format.derive(password);
    }
    boolean merge=previous.isEmpty()&&!revision.isEmpty();
    if(merge)book.importLocal(local(g));
    if(merge)book.inheritImage(legacyImage(g));
    JSONObject selected=book.selected();
    int flags=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    int held=0;
    for(UriPermission grant:folder.resolver.getPersistedUriPermissions()) {
      if(!uri.equals(grant.getUri()))continue;
      if(grant.isReadPermission()) held|=Intent.FLAG_GRANT_READ_URI_PERMISSION;
      if(grant.isWritePermission()) held|=Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    }
    int added=flags & ~held;
    int previousFlags=folder.prefs.getInt("connectionGrantFlags",0) & flags;
    int owned=previous.equals(uri.toString()) ? previousFlags|added : added;
    String cache=selected==null?"":g.seal(selected);
    String wrapped=folder.format.portable?g.seal(new JSONObject().put("key",Gateway.encode(folder.key.getEncoded()))):null;
    if(added!=0)folder.resolver.takePersistableUriPermission(uri,added);
    boolean committed=false;
    try {
      if(create||merge||addRecovery) folder.publish(book.data);
      committed=folder.prefs.edit().remove("localBook").putString("tree",uri.toString()).putString("unlock",wrapped)
          .putInt("connectionGrantFlags",owned)
          .putString("verified",Gateway.hash(folder.record)).putString("model",cache)
          .putString("activeProfile",book.active())
          .putLong("disconnectEpoch",g.epoch()+1).commit();
      if(!committed) throw new IOException();
    } finally {
      if(!committed && added!=0) {
        try { folder.resolver.releasePersistableUriPermission(uri,added); }
        catch(SecurityException ignored) {}
      }
    }
    if(merge||addRecovery)folder.retirePrevious();
    if(previousFlags!=0&&!previous.isEmpty()&&!previous.equals(uri.toString())) {
      try {folder.resolver.releasePersistableUriPermission(Uri.parse(previous),previousFlags);}
      catch(SecurityException ignored) {}
    }
    return !cache.isEmpty();
  }

  private static ConnectionFolder current(Gateway g) throws Exception {
    SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
    ConnectionFolder folder=new ConnectionFolder(g,Uri.parse(prefs.getString("tree","")));
    if(folder.record==null || !Gateway.hash(folder.record).equals(prefs.getString("verified","")))
      throw new IOException();
    folder.key=folder.format.portable
        ? new SecretKeySpec(Base64.decode(g.open(prefs.getString("unlock","")).getString("key"),0),"AES")
        : Gateway.folderKey(false);
    return folder;
  }

  static synchronized void verify(Gateway g,JSONObject config) throws ModelFailure {
    try {
      // Upgrade pre-scheduler installations during the existing background
      // connection check, never by reading a document provider on the UI thread.
      SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
      boolean external=g.folderEnabled();
      if(!external && prefs.contains("activeProfile"))return;
      ConnectionBook book=external?new ConnectionBook(current(g).decode()):local(g);
      if(!prefs.contains("activeProfile")){
        SharedPreferences.Editor edit=prefs.edit().putString("activeProfile",book.active());
        if(!external&&!prefs.contains("localBook"))edit.putString("localBook",g.seal(book.data));
        edit.apply();
      }
      if(!external)return;
      Iterator<String> ids=book.entries.keys();
      while(ids.hasNext())if(ConnectionBook.sameTransport(book.entries.getJSONObject(ids.next()),config))return;
      throw new IOException();
    } catch(Exception e) { throw new ModelFailure("folder"); }
  }

  static String legacyImage(Gateway g) {
    return g.context.getSharedPreferences("image_studio",0).getString("model","gpt-image-1");
  }

  private static ConnectionBook local(Gateway g) throws Exception {
    String cache=g.context.getSharedPreferences("vault",0).getString("localBook","");
    ConnectionBook book=new ConnectionBook(cache.isEmpty()?null:g.open(cache));
    if(cache.isEmpty()&&!g.defaultRevision().isEmpty())book.update(g.open(g.defaultRevision()),true,null);
    return book;
  }

  static synchronized Map<String,String> alternatives(Gateway g) throws Exception {
    return (g.folderEnabled()?new ConnectionBook(current(g).decode()):local(g)).alternatives();
  }

  private static ConnectionBook imageBook(Gateway g,String expected) throws Exception {
    if(expected.isEmpty() || !expected.equals(g.defaultRevision()))throw new ModelFailure("changed");
    ConnectionBook book=g.folderEnabled()?new ConnectionBook(current(g).decode()):local(g);
    if(book.selected()==null || !ConnectionBook.sameTransport(book.selected(),g.open(expected)))
      throw new ModelFailure("changed");
    return book;
  }

  static synchronized JSONObject imageRoutes(Gateway g,String expected) throws Exception {
    return imageBook(g,expected).imageRoutes(legacyImage(g));
  }

  static synchronized void setImageRoute(Gateway g,String expected,String id,String model) throws Exception {
    ConnectionBook book=imageBook(g,expected);
    store(g,expected,g.seal(book.withImageRoute(id,model)));
  }

  static synchronized JSONObject imageProvider(Gateway g) throws Exception {
    return imageBook(g,g.modelRevision()).imageProvider();
  }

  static void store(Gateway g,String expected,String prepared) throws IOException {
    store(g,expected,prepared,false,null);
  }

  static synchronized void store(Gateway g,String expected,String prepared,boolean add,String choose)
      throws IOException {
    SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
    if(!expected.equals(prefs.getString("model",""))) throw new IOException("Changed connection");
    SharedPreferences.Editor edit=prefs.edit();
    boolean deleting = prepared.isEmpty() && choose==null;
    boolean external=g.folderEnabled();
    ConnectionFolder folder;
    try {
      folder=external?current(g):null;
      ConnectionBook book=external?new ConnectionBook(folder.decode()):local(g);
      book.update(prepared.isEmpty()?null:g.open(prepared),add,choose);
      if(add || choose!=null || deleting)book.inheritImage(legacyImage(g));
      JSONObject selected=book.selected();
      edit.putString("activeProfile",book.active());
      if(selected==null)prepared="";
      else if(prepared.isEmpty()||!g.open(prepared).toString().equals(selected.toString()))prepared=g.seal(selected);
      if(external){
        folder.publish(book.data);
        edit.putString("verified",Gateway.hash(folder.record));
      }else if(selected==null)edit.remove("localBook");
      else edit.putString("localBook",g.seal(book.data));
    } catch(Exception e) { throw new ModelFailure(external?"folder":"storage"); }
    if(deleting) edit.putLong("disconnectEpoch",g.epoch()+1);
    if(!edit.putString("model",prepared).commit()) throw new IOException("Could not persist selection");
    if(folder!=null)folder.retirePrevious();
  }
}
