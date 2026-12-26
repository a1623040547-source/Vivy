package app.vivy.android;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Base64;
import java.io.*;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.json.JSONObject;

/** An authenticated collection with one selected connection in a user-selected tree. */
final class ConnectionFolder {
  private static final int MAGIC = 0x56435901, MAX = 131072;
  private static final String PREFIX = "VivyConnection-";
  private final Gateway gateway;
  private final SharedPreferences prefs;
  private final ContentResolver resolver;
  private final Uri tree;
  private final Uri root;
  private Uri file;
  private long generation;
  private byte[] record, salt, key;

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
      ByteBuffer header = ByteBuffer.wrap(record);
      if (header.getInt()!=MAGIC || header.getLong()!=generation) throw new IOException();
      header.get(salt = new byte[16]);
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

  private static byte[] random(int size) {
    byte[] bytes = new byte[size];
    new SecureRandom().nextBytes(bytes);
    return bytes;
  }

  private JSONObject decode() throws Exception {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,record,28,12));
    cipher.updateAAD(record,0,28);
    return new JSONObject(new String(cipher.doFinal(record,40,record.length-40),"UTF-8"));
  }

  // Write a sibling, verify its bytes, then publish. Never truncate the last readable record.
  private void publish(JSONObject value) throws Exception {
    long next = Math.addExact(generation,1);
    byte[] header = ByteBuffer.allocate(28).putInt(MAGIC).putLong(next).put(salt).array();
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"));
    cipher.updateAAD(header);
    byte[] encrypted = cipher.doFinal(value.toString().getBytes("UTF-8"));
    byte[] bytes = ByteBuffer.allocate(40+encrypted.length).put(header).put(cipher.getIV()).put(encrypted).array();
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
      // The read-back revision already won. Some providers retain older encrypted
      // versions or reject deletion. A cleanup failure must not revert the cache.
      if (file != null) {
        try { DocumentsContract.deleteDocument(resolver,file); }
        catch (Exception ignored) {}
      }
    } finally {
      if(temp!=null) DocumentsContract.deleteDocument(resolver,temp);
    }
  }

  static boolean exists(Gateway g, Uri uri) throws Exception {
    return new ConnectionFolder(g,uri).file!=null;
  }

  static synchronized boolean bind(Gateway g, Uri uri, char[] password, boolean create) throws Exception {
    ConnectionFolder folder = new ConnectionFolder(g,uri);
    if(folder.file==null && !create) throw new FileNotFoundException();
    if(folder.file!=null && create) throw new IOException();
    if(folder.file==null) folder.salt=random(16);
    PBEKeySpec spec = new PBEKeySpec(password,folder.salt,600000,256);
    try {
      folder.key=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    } finally { spec.clearPassword(); }
    String previous=folder.prefs.getString("tree","");
    String revision=folder.prefs.getString("model","");
    if(create && !previous.isEmpty()) throw new IOException();
    JSONObject data = create ? new JSONObject().put("entries",new JSONObject()).put("active","") : folder.decode();
    if(create && !revision.isEmpty()) {
      String id = UUID.randomUUID().toString();
      data.put("active",id).getJSONObject("entries").put(id,g.open(revision));
    }
    JSONObject selected = selected(data);
    int flags=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    folder.resolver.takePersistableUriPermission(uri,flags);
    if(create) folder.publish(data);
    String cache=selected==null?"":g.seal(selected);
    String wrapped=g.seal(new JSONObject().put("key",Gateway.encode(folder.key)));
    if(!folder.prefs.edit().putString("tree",uri.toString()).putString("unlock",wrapped)
        .putString("verified",Gateway.hash(folder.record)).putString("model",cache)
        .putLong("disconnectEpoch",g.epoch()+1).commit()) throw new IOException();
    if(!previous.isEmpty()&&!previous.equals(uri.toString())) {
      try {folder.resolver.releasePersistableUriPermission(Uri.parse(previous),flags);}
      catch(SecurityException ignored) {}
    }
    return !cache.isEmpty();
  }

  private static ConnectionFolder current(Gateway g) throws Exception {
    SharedPreferences prefs=g.context.getSharedPreferences("vault",0);
    ConnectionFolder folder=new ConnectionFolder(g,Uri.parse(prefs.getString("tree","")));
    if(folder.record==null || !Gateway.hash(folder.record).equals(prefs.getString("verified","")))
      throw new IOException();
    folder.key=Base64.decode(g.open(prefs.getString("unlock","")).getString("key"),0);
    return folder;
  }

  static synchronized void verify(Gateway g,JSONObject config) throws ModelFailure {
    if(!g.folderEnabled()) return;
    try {
      if(!selected(current(g).decode()).toString().equals(config.toString())) throw new IOException();
    } catch(Exception e) { throw new ModelFailure("folder"); }
  }

  private static JSONObject selected(JSONObject data) throws Exception {
    JSONObject entries = data.getJSONObject("entries");
    String id = data.getString("active");
    if (entries.length()==0 && id.isEmpty()) return null;
    return entries.getJSONObject(id);
  }

  // Only display-safe names and opaque selection IDs cross the UI boundary.
  static synchronized Map<String,String> alternatives(Gateway g) throws Exception {
    JSONObject data = current(g).decode();
    JSONObject entries = data.getJSONObject("entries");
    Map<String,String> result = new LinkedHashMap<>();
    Iterator<String> ids = entries.keys();
    while (ids.hasNext()) {
      String id = ids.next();
      if (id.equals(data.getString("active"))) continue;
      JSONObject cfg = entries.getJSONObject(id);
      String model = cfg.optString("model");
      if (!model.matches("[a-zA-Z0-9._:/-]{1,100}") || model.contains(cfg.optString("token"))
          || (!cfg.optString("pin").isEmpty() && model.contains(cfg.optString("pin")))) model="";
      result.put(id, model+" · "+id.substring(0,8));
    }
    return result;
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
    if(g.folderEnabled()) {
      try {
        ConnectionFolder folder=current(g);
        JSONObject data=folder.decode();
        JSONObject entries=data.getJSONObject("entries");
        String id=data.getString("active");
        if(choose!=null) {
          id=choose;
          prepared=g.seal(entries.getJSONObject(id));
        } else if(deleting) {
          entries.remove(id);
          id=entries.length()==0?"":entries.keys().next();
          if(!id.isEmpty()) prepared=g.seal(entries.getJSONObject(id));
        } else {
          if(add || id.isEmpty()) id=UUID.randomUUID().toString();
          entries.put(id,g.open(prepared));
        }
        folder.publish(data.put("active",id));
        edit.putString("verified",Gateway.hash(folder.record));
      } catch(Exception e) { throw new ModelFailure("folder"); }
    } else if(add || choose!=null) throw new IOException("No folder");
    if(deleting) edit.putLong("disconnectEpoch",g.epoch()+1);
    if(!edit.putString("model",prepared).commit()) throw new IOException("Could not persist selection");
  }
}
