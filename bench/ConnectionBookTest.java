package app.vivy.android;

import java.io.IOException;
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
  public static void main(String[] args)throws Exception{
    ConnectionBook book=new ConnectionBook(null);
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
