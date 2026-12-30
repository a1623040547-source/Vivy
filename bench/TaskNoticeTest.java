package app.vivy.android;

import org.json.JSONObject;

public final class TaskNoticeTest {
  private static void check(boolean passed) {
    if (!passed) throw new AssertionError();
  }

  public static void main(String[] args) throws Exception {
    JSONObject task = new JSONObject().put("thread","A").put("taskId","first").put("status","Answered");
    check(TaskNotice.kind(task,"A","Answered",false).equals("reply"));
    check(TaskNotice.kind(task,"A","Answered",true).isEmpty());
    check(TaskNotice.kind(task,"B","Answered",false).isEmpty());
    check(TaskNotice.kind(task,"A","Completed",false).isEmpty());
    check(TaskNotice.current(task,"first","Answered"));
    check(!TaskNotice.current(task,"another","Answered"));
    check(!TaskNotice.current(task,"first","Running"));
    check(!TaskNotice.newReceipt("first","reply","first/reply"));
    check(TaskNotice.newReceipt("first","done","first/attention"));
    check(TaskNotice.newReceipt("next","reply","first/reply"));
    check(!TaskNotice.matches(null,null));
    check(!TaskNotice.matches("new","old"));
    check(TaskNotice.matches("new","new"));
    for (String flag : new String[]{"manual","reviewOnly","userStopped","roomOrigin","roomForeground"}) {
      task.put(flag,true);
      check(TaskNotice.kind(task,"A","Answered",false).isEmpty());
      task.remove(flag);
    }
    JSONObject delegated=new JSONObject(task.toString()).put("roomOwner","assistant/id").put("roomOrigin","uid/slot");
    check(TaskNotice.kind(delegated,"A","Answered",false).equals("reply"));
    check(TaskNotice.kind(delegated,"A","Answered",true).isEmpty());
    for(String flag:new String[]{"roomForeground","reviewPath","scheduledBy","userStopped","reviewOnly"}){
      delegated.put(flag,true);
      check(TaskNotice.kind(delegated,"A","Answered",false).isEmpty());
      delegated.remove(flag);
    }
    check(TaskNotice.kind(delegated.put("roomOwner","chat/ordinary"),"A","Answered",false).isEmpty());
    for (String result : new String[]{"Running","Interrupted","Cancelled","Transferred","Awaiting install","Paused"}) {
      check(TaskNotice.kind(task.put("status", result),"A",result,false).isEmpty());
    }
    for (String result : new String[]{"Waiting","Review required"}) {
      check(TaskNotice.kind(task.put("status", result),"A",result,false).equals("attention"));
    }
    check(TaskNotice.kind(task.put("status","Provider failed"),"A","Provider failed",false).equals("failed"));
    check(TaskNotice.access(32,false,true,true).equals("available"));
    check(TaskNotice.access(33,false,false,true).equals("permission_required"));
    check(TaskNotice.access(36,true,false,true).equals("unavailable"));
    check(TaskNotice.access(36,true,true,false).equals("unavailable"));
    check(TaskNotice.access(36,true,true,true).equals("available"));
    System.out.println("Task notification scope, outcomes, stale receipts and permission states passed");
  }
}
