package app.vivy.android;

import org.json.*;
import java.io.IOException;

final class GroupReadTest {
  public static void main(String[] args)throws Exception{
    JSONObject files=new JSONObject().put("f/a","a").put("f/b","b").put("other","x");
    String size="A".repeat(11999)+"😀";
    for(int i=0;i<4;i++)files.put("f/"+i,size);
    JSONObject q=new JSONObject().put("revision","r")
        .put("paths",new JSONArray().put("f/a").put("f/0").put("f/a"));
    JSONObject answer=ProjectInspection.group("r",files,q,"f/");
    JSONArray rows=answer.getJSONArray("files");
    if(!answer.getBoolean("partial") || rows.length()!=2 || rows.getJSONObject(1).getInt("next")!=11999 ||
        rows.getJSONObject(1).getString("body").length()!=11999)throw new AssertionError();
    for(String bad:new String[]{"[]","['f/a','other']","['f/a','f/no']","['f/0','f/1','f/2','f/3']","['f/a',3]"}){
      try{ProjectInspection.group("r",files,q.put("paths",new JSONArray(bad)),"f/");throw new AssertionError();}
      catch(IOException expected){}
    }
    try{ProjectInspection.group("r2",files,q.put("paths",new JSONArray().put("f/a")),"f/");throw new AssertionError();}
    catch(IOException expected){}
    System.out.println("One revision, partial, boundary, missing path, count, dedup and size passed.");
  }
}
