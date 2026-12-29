package app.vivy.android;

import android.database.Cursor;
import org.json.JSONArray;
import org.json.JSONObject;

/** Native tools share the same durable orders, identities and Android leases as application rooms. */
final class BackgroundWork {
  static JSONObject call(Main a,String thread,String job,String tool,JSONObject args) throws Exception {
    JSONObject t=a.task;
    long epoch=a.access.epoch();
    boolean room=t.optBoolean("roomForeground");
    if(!a.access.automatic() || !thread.equals(a.thread) || !job.equals(t.getString("taskId"))
        || (!room && t.has("roomOwner")) || t.optBoolean("planMode"))return error("inactive_source");
    String owner=room?t.getString("roomOwner"):"chat/"+thread;
    String source=room?t.getString("roomOrigin"):job;
    if(source.isBlank() || owner.isBlank())return error("missing_source");
    RoomOrders orders=new RoomOrders(a.versions.db);
    if(tool.equals("task_status")){
      String id=args.optString("job");
      if(!id.isBlank()){
        RoomOrders.Order o=orders.byJob(id);
        return o!=null && owner.equals(o.room)?receipt(orders,o):error("unknown_job");
      }
      JSONArray rows=new JSONArray();
      try(Cursor c=a.versions.db.rawQuery("SELECT job FROM room_orders WHERE room=? AND job IS NOT NULL ORDER BY rowid DESC LIMIT 10",new String[]{owner})){
        while(c.moveToNext())rows.put(receipt(orders,orders.byJob(c.getString(0))));
      }
      return new JSONObject().put("jobs",rows);
    }
    String slot=args.getString("slot").trim(), path=args.getString("path"), goal=args.getString("goal").trim();
    if(slot.isEmpty() || slot.length()>128 || goal.isEmpty() || goal.length()>4000)return error("invalid_assignment");
    if(!a.gateway.ready() || !a.gateway.canSchedule())return error("background_unavailable");
    String origin=source+"/"+slot;
    String binding=new JSONObject().put("sourceUid",source).put("thread",thread).put("slot",slot).toString();
    RoomOrders.Order old=orders.find(owner,origin);
    if(old!=null && "cancelled".equals(old.state))return error("cancelled");
    JSONObject target=old==null?a.space.resolveRoomTarget(path):new JSONObject(old.target);
    if(target==null || !path.equals(target.getString("path")))return error("invalid_or_rebound_target");
    RoomOrders.Order o=orders.reserve(owner,origin,binding,target.toString(),goal,
        () -> a.access.automatic() && epoch==a.access.epoch() && t==a.task && thread.equals(a.thread));
    if("pending".equals(o.state)){
      try { RoomExecution.INSTANCE.enqueue(a,o); }
      catch(Exception failure){return receipt(orders,o).put("error","schedule_unconfirmed");}
    }
    return receipt(orders,orders.byJob(o.job));
  }

  private static JSONObject receipt(RoomOrders orders, RoomOrders.Order o) throws Exception {
    return new JSONObject().put("job",o.job).put("thread",o.thread).put("origin",o.origin)
        .put("target",new JSONObject(o.target)).put("goal",o.goal.substring(0,Math.min(160,o.goal.length())))
        .put("status",orders.result(o));
  }

  private static JSONObject error(String code) throws Exception {return new JSONObject().put("error",code);}
}
