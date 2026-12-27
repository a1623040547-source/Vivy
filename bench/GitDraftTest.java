package app.vivy.android;

import org.json.*;

public final class GitDraftTest {
  private static void check(boolean value) { if(!value)throw new AssertionError(); }

  public static void main(String[] args) throws Exception {
    for(String action:new String[]{"apply_change","remove_change"}) {
      JSONObject proof=new JSONObject().put("revision","new").put("live","old").put("thread","one")
          .put("name","Layout").put("version","2").put("action",action);
      JSONObject previous=new JSONObject().put("gitDraft",proof).put("taskId","earlier")
          .put("targetId","/vivy").put("thread","one").put("status","Draft saved").put("base",4)
          .put("writtenRevision","new");
      JSONObject carried=GitDraft.carry(previous,"one",4,"new");
      check(carried!=null && !proof.has("owner"));
      check(GitDraft.carry(previous,"two",4,"new")==null);
      check(GitDraft.carry(previous,"one",5,"new")==null);
      check(GitDraft.carry(previous,"one",4,"changed")==null);
      for(String key:new String[]{"userStopped","deliveryStarted","merge","failedBuildRevision","projectId"})
        check(GitDraft.carry(new JSONObject(previous.toString()).put(key,true),"one",4,"new")==null);
      check(GitDraft.carry(previous.put("status","Cancelled"),"one",4,"new")==null);
      JSONObject request=new JSONObject().put("action",action).put("name","Layout").put("version","2")
          .put("purpose","install");
      JSONObject selected=new JSONObject();
      if(action.equals("apply_change"))selected.put("Layout","2");
      check(GitDraft.matches(carried,request,"one","next","old","new",selected));
      for(String field:new String[]{"name","version","action","purpose"})
        check(!GitDraft.matches(carried,new JSONObject(request.toString()).put(field,"other"),
            "one","next","old","new",selected));
      check(!GitDraft.matches(carried,request,"two","next","old","new",selected));
      check(!GitDraft.matches(carried,request,"one","earlier","old","new",selected));
      check(!GitDraft.matches(carried,request,"one","next","updated","new",selected));
      check(!GitDraft.matches(carried,request,"one","next","old","stale",selected));
      check(!GitDraft.matches(carried,request,"one","next","old","new",selected.put("Layout","1")));
      NativeTools tools=new NativeTools(true,false,false,new JSONArray().put(
          new JSONObject().put("skill","git").put("action",action)));
      tools.buildContext="{}";
      tools.gitReview=carried;
      JSONObject packet=new JSONObject("{tools:[{type:function,name:skill_call}]}");
      tools.scope(packet);
      check(packet.getJSONArray("tools").length()==1 && packet.getString("instructions").contains("Layout")
          && !packet.getString("instructions").contains("earlier"));
      JSONObject result=tools.action("skill_call",new JSONObject().put("namespace","git")
          .put("action",action).put("args",new JSONObject("{name:Layout,version:'2',purpose:install}")));
      check(result.getString("op").equals("skill") && result.getString("purpose").equals("install"));
    }
    System.out.println("Git draft: apply/remove, ownership, version, stale approval, native tool routing passed");
  }
}
