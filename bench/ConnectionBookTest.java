package app.vivy.android;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.Key;
import java.security.GeneralSecurityException;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.json.JSONObject;

public final class ConnectionBookTest {
  static void check(boolean ok){if(!ok)throw new AssertionError();}
  static JSONObject fixture(String model,String label)throws Exception{
    return new JSONObject().put("url","https://example.invalid/v1/responses")
        .put("token","test-only").put("model",model).put("displayName",label).put("pin","sample-pin");
  }
  static void rejects(JSONObject cfg,String url,String pin)throws Exception{
    try{ConnectionBook.credential(cfg,url,pin,"");throw new AssertionError();}
    catch(IOException expected){}
  }
  static void denied(ConnectionRecord format,Key key,byte[] data)throws Exception{
    try{format.open(key,data);throw new AssertionError();}
    catch(GeneralSecurityException expected){}
  }
  static void records(ConnectionBook book)throws Exception{
    KeyGenerator generator=KeyGenerator.getInstance("AES");
    Key local=generator.generateKey();
    ConnectionRecord device=new ConnectionRecord(false);
    byte[] saved=device.seal(local,1,book.data);
    check(!new String(saved,"ISO-8859-1").contains("test-only"));
    ConnectionRecord reopened=new ConnectionRecord(saved,1);
    check(!reopened.portable);
    denied(reopened,generator.generateKey(),saved);
    byte[] changed=saved.clone();
    changed[12]^=1;
    denied(new ConnectionRecord(changed,1),local,changed);
    try{new ConnectionRecord(saved,2);throw new AssertionError();}catch(IOException expected){}
    JSONObject restored=reopened.open(local,saved);
    check(new ConnectionBook(restored).active().equals(book.active()));

    char[] phrase="test-only recovery".toCharArray();
    ConnectionRecord portable=new ConnectionRecord(true);
    byte[] converted=portable.seal(portable.derive(phrase),2,restored);
    ConnectionRecord reinstall=new ConnectionRecord(converted,2);
    check(reinstall.portable);
    denied(reinstall,reinstall.derive("wrong phrase".toCharArray()),converted);
    check(reinstall.open(reinstall.derive(phrase),converted).toString().equals(restored.toString()));
    check(reopened.open(local,saved).toString().equals(restored.toString()));

    // Independent fixture matching the original v1 writer.
    byte[] salt=new byte[16]; new java.security.SecureRandom().nextBytes(salt);
    byte[] header=ByteBuffer.allocate(28).putInt(0x56435901).putLong(9).put(salt).array();
    Key key=new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(new PBEKeySpec(phrase,salt,600000,256)).getEncoded(),"AES");
    Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE,key);
    cipher.updateAAD(header);
    byte[] body=cipher.doFinal(book.data.toString().getBytes("UTF-8"));
    byte[] old=ByteBuffer.allocate(40+body.length).put(header).put(cipher.getIV()).put(body).array();
    ConnectionRecord original=new ConnectionRecord(old,9);
    check(original.portable && original.open(original.derive(phrase),old).toString().equals(restored.toString()));
    System.out.println("Folder records: device binding, recovery conversion, old v1 and rejected reads passed");
  }
  static void routes()throws Exception {
    ConnectionBook book=new ConnectionBook(null);
    book.update(fixture("paint","Image service").put("url","https://art.invalid/v1/responses")
        .put("token","image-secret").put("pin","image-pin").put("imageModel","art-model"),true,null);
    String art=book.active();
    check(book.imageProvider()==book.selected());
    book.update(fixture("chat","Chat").put("chatgpt",true),true,null);
    String chat=book.active();
    book.update(fixture("deep","Other").put("url","https://api.deepseek.com/v1/chat/completions"),true,null);
    String deep=book.active();
    check(book.imageProvider()==null);
    book.update(null,false,chat);
    check(book.imageProvider()==null);
    for(String bad:new String[]{"self",deep,"missing",chat}) {
      try {book.withImageRoute(bad,"art-model");throw new AssertionError();}catch(IOException expected){}
    }
    String persisted=book.data.toString();
    java.util.Map<String,String> saved=book.savedModels();
    check(saved.size()==3 && saved.keySet().iterator().next().equals(chat));
    check("Image service · paint".equals(saved.get(art)) && saved.get(chat).endsWith("chat"));
    check(book.data.toString().equals(persisted) && !saved.toString().contains("test-only"));
    ConnectionBook hidden=new ConnectionBook(null);
    hidden.update(fixture("test-only","sample-pin"),true,null);
    check(hidden.savedModels().get(hidden.active()).isEmpty());
    JSONObject options=book.imageRoutes("legacy");
    check(options.getJSONArray("choices").length()==1 && options.getString("selected").isEmpty());
    check(!options.toString().contains("secret") && !options.toString().contains("image-pin")
        && !options.toString().contains("https") && !options.toString().contains("test-only"));
    book.update(book.withImageRoute(art,"art-alternate"),false,null);
    records(book);
    book=new ConnectionBook(new JSONObject(book.data.toString()));
    check(book.selected().getString("token").equals("test-only"));
    check(book.imageProvider().getString("token").equals("image-secret"));
    check(book.imageProvider().getString("pin").equals("image-pin"));
    check(ImageGeneration.endpoint(book.imageProvider()).toString().equals("https://art.invalid/v1/images/generations"));
    check(book.imageRoutes("").getString("model").equals("art-alternate"));
    book.update(null,false,deep);
    check(book.imageProvider()==null);
    book.update(null,false,chat);
    check(art.equals(book.imageRoutes("").getString("selected")));
    ConnectionBook duplicate=new ConnectionBook(new JSONObject(book.data.toString()));
    duplicate.importLocal(book);
    check(duplicate.entries.length()==book.entries.length());
    ConnectionBook merged=new ConnectionBook(null);
    merged.entries.put(art,fixture("collision","Another account"));
    merged.data.put("active",art);
    merged.importLocal(book);
    merged.update(null,false,chat);
    check(!art.equals(merged.imageRoutes("").getString("selected")));
    check(merged.imageProvider().getString("token").equals("image-secret"));
    book.update(book.withImageRoute("",""),false,null);
    check(book.imageProvider()==null);
    book.update(book.withImageRoute(art,"art-model"),false,null);
    book.update(null,false,art);
    book.update(new JSONObject(book.selected().toString()).put("displayName","Renamed"),false,null);
    book.update(null,false,chat);
    check(book.imageProvider()!=null);
    book.update(null,false,art);
    book.update(fixture("updated","New service"),false,null);
    book.update(null,false,chat);
    check(book.imageProvider()==null);
    book.update(book.withImageRoute(art,"new-art"),false,null);
    book.update(null,false,art);
    book.update(null,false,null);
    book.update(null,false,chat);
    check(book.imageProvider()==null);
    System.out.println("Image routing: separate credentials, selection, merge, revocation, edit and deletion passed");
  }

  public static void main(String[] args)throws Exception{
    ConnectionBook book=new ConnectionBook(null);
    routes();
    JSONObject legacy=fixture("main","");legacy.remove("displayName");
    JSONObject migrated=fixture("main","renamed").put("imageModel","new-default");
    check(ConnectionBook.sameTransport(migrated,legacy));
    for(String field:new String[]{"url","pin","token","model"})
      check(!ConnectionBook.sameTransport(new JSONObject(migrated.toString()).put(field,"changed"),legacy));
    check(!ConnectionBook.sameTransport(new JSONObject(),new JSONObject()));
    book.update(legacy,true,null);
    String first=book.active();
    book.update(fixture("second","工作").put("imageModel","img-b"),true,null);
    String second=book.active();
    book.inheritImage("legacy-img");
    check(!first.equals(second)&&book.alternatives().get(first).equals("main"));
    book=new ConnectionBook(new JSONObject(book.data.toString()));
    check(book.selected().getString("imageModel").equals("img-b"));
    book.update(null,false,first);
    check(book.selected().getString("imageModel").equals("legacy-img"));
    JSONObject edited=new JSONObject(book.selected().toString()).put("displayName","工作");
    book.update(edited,false,null);
    check(first.equals(book.active())&&book.entries.length()==2);
    check(book.alternatives().get(second).startsWith("工作 · "));
    check(ConnectionBook.credential(edited,edited.getString("url"),"sample-pin","").equals("test-only"));
    rejects(edited,"https://other.invalid","sample-pin");
    rejects(edited,edited.getString("url"),"changed-pin");
    rejects(null,edited.getString("url"),"sample-pin");
    check(ConnectionBook.label(fixture("test-only","label-sample-pin")).isEmpty());
    ConnectionBook folder=new ConnectionBook(null);
    folder.importLocal(book);
    check(folder.active().equals(first)&&folder.entries.length()==2);
    folder=new ConnectionBook(new JSONObject(folder.data.toString()));
    records(folder);
    folder.update(null,false,second);
    folder.update(fixture("unique","existing"),false,null);
    folder.importLocal(book);
    check(folder.entries.length()==3 && folder.selected().getString("model").equals("unique"));
    try {book.update(null,false,"stale");throw new AssertionError();}catch(org.json.JSONException expected){}
    check(first.equals(book.active()));
    book.update(null,false,null);
    check(book.active().equals(second)&&book.selected().getString("imageModel").equals("img-b"));
    book.update(null,false,null);
    check(book.selected()==null&&book.entries.length()==0);
    System.out.println("Connection book: migration, restore, names, binding, credential scope, switch and deletion passed");
  }
}
