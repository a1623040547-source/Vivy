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
  private void publish(JSONObject value, JSONObject receipt) throws Exception {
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
      receipt.put("verified",Gateway.hash(bytes));
      // Journal only a sealed candidate. A crash before rename cannot promote it.
      if(!prefs.edit().putString("pendingTree",tree.toString())
          .putString("pendingConnection",gateway.seal(receipt)).commit())throw new IOException();
      Uri written = DocumentsContract.renameDocument(resolver,temp,PREFIX+next+".vcy");
      if(written==null) throw new IOException();
      temp=null;
      if(!Arrays.equals(bytes,new ConnectionFolder(gateway,tree).record)) throw new IOException();
      record=bytes;
    } catch(Exception failure) {
      // A reported failure may still have renamed the document. Release the
      // provisional grant only if the prior version is still authoritative.
      if(temp!=null && prefs.contains("pendingConnection")) {
        try {
          if(Arrays.equals(record,new ConnectionFolder(gateway,tree).record))clearPending(prefs);
        } catch(Exception unknown) { failure.addSuppressed(unknown); }
      }
      throw failure;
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

  private JSONObject receipt(String cache,String active,String unlock,int owned,int added,long epoch)
      throws Exception {
    return new JSONObject().put("tree",tree.toString()).put("model",cache).put("active",active)
        .put("localSource",prefs.contains("tree")?null:localSource(prefs))
        .put("previous",prefs.getString("tree","")).put("priorFlags",prefs.getInt("connectionGrantFlags",0))
        .put("unlock",unlock).put("owned",owned).put("added",added).put("epoch",epoch);
  }

  private void complete(JSONObject r) throws Exception {
    String previous=r.getString("previous");
    if(!prefs.edit().remove("localBook").putString("tree",tree.toString())
        .putString("unlock",r.has("unlock")?r.getString("unlock"):null)
        .putInt("connectionGrantFlags",r.getInt("owned"))
        .putString("verified",r.getString("verified")).putString("model",r.getString("model"))
        .putString("activeProfile",r.getString("active"))
        .putLong("disconnectEpoch",r.getLong("epoch")).commit())throw new IOException();
    if(!previous.isEmpty() && !previous.equals(tree.toString()))
      FolderGrants.release(gateway.context,Uri.parse(previous),r.getInt("priorFlags"));
    clearPending(prefs);
  }

  static boolean usesTree(Context context,String uri) {
    SharedPreferences prefs=context.getSharedPreferences("vault",0);
    return uri.equals(prefs.getString("tree","")) || uri.equals(prefs.getString("pendingTree",""));
  }

  private static void clearPending(SharedPreferences prefs) throws IOException {
    if(prefs.contains("pendingConnection") &&
        !prefs.edit().remove("pendingConnection").remove("pendingTree").commit())throw new IOException();
  }

  // Invoked on the workspace executor, before schedules inspect the selected profile.
  static synchronized void restore(Context context) {
    if(!context.getSharedPreferences("vault",0).contains("pendingConnection"))return;
    try { settle(new Gateway(context)); }
    catch(Exception inaccessible) { /* Retry at the next explicit store access. */ }
  }

  private static void settle(Gateway g) throws Exception {
    SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
    if(!prefs.contains("pendingConnection"))return;
    JSONObject r=g.open(prefs.getString("pendingConnection",""));
    Uri target=Uri.parse(r.getString("tree"));
    ConnectionFolder folder=new ConnectionFolder(g,target);
    if(folder.record!=null && Gateway.hash(folder.record).equals(r.getString("verified"))) {
      folder.complete(r);
    } else {
      // Rename did not land, or a different revision won. Never trust that file automatically.
      clearPending(prefs);
      FolderGrants.release(g.context,target,r.getInt("added"));
    }
  }

  private static String localSource(SharedPreferences prefs) throws Exception {
    return Gateway.hash((prefs.getString("model","")+"|"+prefs.getString("localBook","")).getBytes("UTF-8"));
  }

  // A first-time export has not transferred authority until the vault is committed.
  // Never fall back from an already bound folder or from a damaged local collection.
  private static ConnectionBook originalLocal(Gateway g, JSONObject receipt) throws Exception {
    SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
    if(g.folderEnabled() || !receipt.getString("previous").isEmpty()
        || !receipt.getString("tree").equals(prefs.getString("pendingTree",""))
        || (receipt.has("localSource") && !localSource(prefs).equals(receipt.getString("localSource"))))
      throw new IOException();
    ConnectionBook book=local(g);
    if(book.selected()==null || !ConnectionBook.sameTransport(book.selected(),g.open(g.defaultRevision()))
        || (prefs.contains("activeProfile") && !book.active().equals(prefs.getString("activeProfile",""))))
      throw new IOException();
    return book;
  }

  private static ConnectionBook readableLocal(Gateway g) throws Exception {
    try { settle(g); return null; }
    catch(SecurityException | FileNotFoundException denied) {
      SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
      if(g.folderEnabled() || !prefs.contains("pendingConnection"))throw denied;
      return originalLocal(g,g.open(prefs.getString("pendingConnection","")));
    }
  }

  static final class Selection {
    final Protection mode;
    private final String source, destination, pending;
    private final Uri uri;
    final boolean migrating, replacing;

    Selection(ConnectionFolder target, Protection mode) throws Exception {
      this.mode=mode;
      uri=target.tree;
      source=target.prefs.getString("tree","");
      pending=target.prefs.getString("pendingConnection","");
      destination=target.record==null?"":Gateway.hash(target.record);
      migrating=mode==Protection.NEW && !source.isEmpty();
      replacing=!pending.isEmpty();
    }
  }

  static synchronized Selection inspect(Gateway g, Uri uri) throws Exception {
    // Explicitly selecting the original folder can abandon a pending migration.
    // Inspection alone never changes ownership or acknowledges a pending write.
    SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
    if(prefs.contains("pendingConnection") && uri.toString().equals(prefs.getString("tree",""))
        && !uri.toString().equals(prefs.getString("pendingTree",""))) {
      ConnectionFolder original=current(g);
      original.decode();
      return new Selection(original,protection(original));
    }
    if(readableLocal(g)!=null && uri.toString().equals(prefs.getString("pendingTree","")))throw new IOException();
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
    SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
    if(!uri.equals(selection.uri) || !selection.pending.equals(prefs.getString("pendingConnection","")))throw new IOException();
    JSONObject cancel=null;
    if(!selection.pending.isEmpty()) {
      cancel=g.open(selection.pending);
      String source=uri.toString();
      if(source.equals(cancel.getString("tree")))throw new IOException();
      if(selection.source.isEmpty())originalLocal(g,cancel);
      else if(!source.equals(cancel.getString("previous")) || !source.equals(prefs.getString("tree",""))
          || !selection.destination.equals(prefs.getString("verified","")))throw new IOException();
    }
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
    String cache=selected==null?"":g.seal(selected);
    String wrapped=folder.format.portable?g.seal(new JSONObject().put("key",Gateway.encode(folder.key.getEncoded()))):null;
    int previousFlags=folder.prefs.getInt("connectionGrantFlags",0) & flags;
    int added=FolderGrants.begin(g.context,uri);
    int owned=previous.equals(uri.toString()) ? previousFlags|added : added;
    boolean committed=false;
    try {
      if(cancel!=null) {
        // The user confirmed the same verified source and unlocked it successfully.
        clearPending(prefs);
        FolderGrants.release(g.context,Uri.parse(cancel.getString("tree")),cancel.getInt("added"));
      }
      JSONObject receipt=folder.receipt(cache,book.active(),wrapped,owned,added,g.epoch()+1);
      if(create||merge||addRecovery) folder.publish(book.data,receipt);
      else receipt.put("verified",Gateway.hash(folder.record));
      folder.complete(receipt);
      committed=true;
    } finally {
      FolderGrants.finish(g.context,uri,committed?0:added);
    }
    if(merge||addRecovery)folder.retirePrevious();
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
      ConnectionBook original=readableLocal(g);
      if(original!=null) {
        if(!ConnectionBook.sameTransport(original.selected(),config))throw new IOException();
        return;
      }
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
    ConnectionBook original=readableLocal(g);
    if(original!=null)return original.alternatives();
    return (g.folderEnabled()?new ConnectionBook(current(g).decode()):local(g)).alternatives();
  }

  private static ConnectionBook checkedBook(Gateway g,String expected) throws Exception {
    ConnectionBook original=readableLocal(g);
    if(expected.isEmpty() || !expected.equals(g.defaultRevision()))throw new ModelFailure("changed");
    if(original!=null)return original;
    ConnectionBook book=g.folderEnabled()?new ConnectionBook(current(g).decode()):local(g);
    if(book.selected()==null || !ConnectionBook.sameTransport(book.selected(),g.open(expected)))
      throw new ModelFailure("changed");
    return book;
  }

  static synchronized ConnectionBook routingBook(Gateway g,String expected) throws Exception {
    // Persist a stable profile ID on pre-book installations before taking the snapshot.
    if(!g.context.getSharedPreferences("vault",0).contains("activeProfile"))verify(g,g.open(expected));
    return checkedBook(g,expected);
  }

  static synchronized List<ConnectionBook.DefaultModel> routingDefaults(Gateway g,String expected) throws Exception {
    return new ArrayList<>(checkedBook(g,expected).defaults().values());
  }

  static synchronized JSONObject imageRoutes(Gateway g,String expected) throws Exception {
    return checkedBook(g,expected).imageRoutes(legacyImage(g));
  }

  static synchronized void setImageRoute(Gateway g,String expected,String id,String model) throws Exception {
    ConnectionBook book=checkedBook(g,expected);
    store(g,expected,g.seal(book.withImageRoute(id,model)));
  }

  static synchronized JSONObject imageProvider(Gateway g) throws Exception {
    return checkedBook(g,g.modelRevision()).imageProvider();
  }

  static void store(Gateway g,String expected,String prepared) throws IOException {
    store(g,expected,prepared,false,null);
  }

  static synchronized void store(Gateway g,String expected,String prepared,boolean add,String choose)
      throws IOException {
    store(g,expected,prepared,add,choose,false);
  }

  static synchronized void store(Gateway g,String expected,String prepared,boolean add,String choose,
      boolean retainChat) throws IOException {
    SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
    try { settle(g); } catch(Exception unavailable){throw new ModelFailure("folder");}
    if(!expected.equals(prefs.getString("model",""))) throw new IOException("Changed connection");
    SharedPreferences.Editor edit=prefs.edit();
    boolean deleting = prepared.isEmpty() && choose==null;
    boolean external=g.folderEnabled();
    ConnectionFolder folder;
    try {
      folder=external?current(g):null;
      ConnectionBook book=external?new ConnectionBook(folder.decode()):local(g);
      String active=book.active();
      if(retainChat && (!add || choose!=null || prepared.isEmpty() || active.isEmpty()
          || !ConnectionBook.sameTransport(book.selected(),g.open(expected))))throw new IOException("Changed chat");
      book.update(prepared.isEmpty()?null:g.open(prepared),add,choose);
      if(retainChat)book.update(null,false,active);
      if(add || choose!=null || deleting)book.inheritImage(legacyImage(g));
      JSONObject selected=book.selected();
      edit.putString("activeProfile",book.active());
      if(retainChat && selected.toString().equals(g.open(expected).toString()))prepared=expected;
      else if(selected==null)prepared="";
      else if(prepared.isEmpty()||!g.open(prepared).toString().equals(selected.toString()))prepared=g.seal(selected);
      if(external){
        JSONObject receipt=folder.receipt(prepared,book.active(),prefs.getString("unlock",null),
            prefs.getInt("connectionGrantFlags",0),0,g.epoch()+(deleting?1:0));
        folder.publish(book.data,receipt);
        folder.complete(receipt);
        folder.retirePrevious();
        return;
      }else if(selected==null)edit.remove("localBook");
      else edit.putString("localBook",g.seal(book.data));
    } catch(Exception e) { throw new ModelFailure(external?"folder":"storage"); }
    if(deleting) edit.putLong("disconnectEpoch",g.epoch()+1);
    if(!edit.putString("model",prepared).commit()) throw new IOException("Could not persist selection");
  }
}
