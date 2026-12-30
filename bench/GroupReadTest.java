package app.vivy.android;

import org.json.*;
import java.io.IOException;

final class GroupReadTest {
  public static void main(String[] args)throws Exception{
    // Reserve space for the actual controller.js repeat flag. Count JSON escaping, not body length.
    JSONObject read=new JSONObject("{action:read,path:'f/a'}");
    JSONObject data=new JSONObject().put("f/a","X");
    int bodyLimit=10487-ProjectInspection.inspect("p","r","",data,read).toString().length();
    String exact="X".repeat(bodyLimit-2)+"😀";
    JSONObject row=ProjectInspection.inspect("p","r","",data.put("f/a",exact),read);
    ProjectInspection.requireWholeReview(row);
    if(row.put("repeat",true).toString().length()!=10500)throw new AssertionError();
    for(String bad:new String[]{exact+"X","\"".repeat(6000),"X".repeat(48001)," ","z\ud800"}){
      JSONObject oversized=ProjectInspection.inspect("p","r","",data.put("f/a",bad),read);
      try{ProjectInspection.requireWholeReview(oversized);throw new AssertionError();}
      catch(IOException expected){}
    }
    try{ProjectInspection.requireWholeReview(row.put("next",12).put("body","small"));throw new AssertionError();}
    catch(IOException expected){}
    System.out.println("PASS whole reviewer observation including escaped JSON, repeat, surrogate and next");
    JSONObject tree=new JSONObject().put("a/one","target").put("ab/two","target outside");
    for(boolean grouped:new boolean[]{false,true}){
      JSONObject scoped=new JSONObject("{action:search,query:target,revision:r}");
      if(grouped)scoped.put("also",new JSONArray().put("outside"));
      JSONObject found=ProjectInspection.roomSearch("r",tree,scoped,"a/");
      JSONArray rows=found.getJSONArray("matches");
      if(rows.length()!=1 || !rows.getJSONObject(0).getString("path").equals("a/one") ||
          found.toString().contains("ab/two"))throw new AssertionError(found);
    }
    JSONObject demo=new JSONObject().put("board.kt","Open the board\nTap to add").put("nav.xml","menu");
    JSONObject query=new JSONObject("{query:'Open',also:['board','Tap','nav','tap','Tap'],revision:'r'}");
    JSONObject result=ProjectInspection.searchGroup("r",demo,query);
    JSONArray hits=result.getJSONArray("matches");
    if(hits.length()!=2 || hits.getJSONObject(0).getJSONArray("terms").length()!=2 ||
        hits.getJSONObject(1).getInt("line")!=2 || !result.getJSONArray("misses").getString(0).equals("tap") ||
        result.getJSONArray("filenameHints").length()!=2)throw new AssertionError(result);
    String hint=result.getString("hint");
    if(!hint.contains("For filename-only terms") || !hint.contains("For misses") || !hint.contains("project_list") || !hint.contains("project_read"))throw new AssertionError(result);
    JSONObject partial=ProjectInspection.searchGroup("r",demo,new JSONObject("{query:'Open',also:['absent','missing'],revision:'r'}"));
    String fallback=partial.getString("hint");
    if(!fallback.contains("project_list") || fallback.contains("project_read") ||
        fallback.indexOf("project_list")!=fallback.lastIndexOf("project_list"))throw new AssertionError(partial);
    if(ProjectInspection.searchGroup("r",demo,new JSONObject("{query:'Open',also:['board'],revision:'r'}")).has("hint"))
      throw new AssertionError("Full literal matches should stay compact");
    for(String bad:new String[]{"[]","[' ']","[1]","[a,b,c,d,e,f,g,h]"}){
      try{ProjectInspection.searchGroup("r",demo,query.put("also",new JSONArray(bad)));throw new AssertionError();}
      catch(IOException expected){}
    }
    query.put("also",new JSONArray().put("Tap"));
    try{ProjectInspection.searchGroup("changed",demo,query);throw new AssertionError();}
    catch(IOException expected){}
    try{ProjectInspection.searchGroup("r",demo.put("many","Tap\n".repeat(31)),query);throw new AssertionError();}
    catch(IOException expected){}
    try{ProjectInspection.searchGroup("r",demo.put("many",("Tap"+"x".repeat(400)+"\n").repeat(27)),query);throw new AssertionError();}
    catch(IOException expected){}
    JSONObject files=new JSONObject().put("f/a","a").put("f/b","b").put("other","x");
    String size="A".repeat(8191)+"😀";
    for(int i=0;i<4;i++)files.put("f/"+i,size);
    JSONObject q=new JSONObject().put("revision","r")
        .put("paths",new JSONArray().put("f/a").put("f/0").put("f/a"));
    JSONObject answer=ProjectInspection.group("r",files,q,"f/");
    JSONArray rows=answer.getJSONArray("files");
    if(!answer.getBoolean("partial") || rows.length()!=2 || rows.getJSONObject(1).getInt("next")!=8191 ||
        rows.getJSONObject(1).getString("body").length()!=8191)throw new AssertionError();
    JSONArray group=new JSONArray();
    for(int i=0;i<8;i++){group.put("f/"+i);files.put("f/"+i,"a".repeat(1400));}
    try{ProjectInspection.group("r",files,q.put("paths",group),"f/");throw new AssertionError();}
    catch(IOException expected){}
    for(int i=0;i<8;i++)files.put("f/"+i,"a".repeat(512));
    if(ProjectInspection.group("r",files,q,"f/").getJSONArray("files").length()!=8)throw new AssertionError();
    for(int i=0;i<4;i++)files.put("f/"+i,size);
    for(String bad:new String[]{"[]","['f/a','other']","['f/a','f/no']","['f/0','f/1','f/2','f/3']","['f/a',3]"}){
      try{ProjectInspection.group("r",files,q.put("paths",new JSONArray(bad)),"f/");throw new AssertionError();}
      catch(IOException expected){}
    }
    try{ProjectInspection.group("r2",files,q.put("paths",new JSONArray().put("f/a")),"f/");throw new AssertionError();}
    catch(IOException expected){}
    System.out.println("One revision, partial, boundary, missing path, count, dedup and size passed.");
  }
}
