package app.vivy.android;

import java.util.UUID;

/** A widget identifies a committed user turn, never the latest job in that chat. */
public final class WidgetRoute {
    private WidgetRoute() {}
    static final String ACTION = "app.vivy.android.SHOW_WIDGET_TURN";
    // An ordinary live turn has a startJob before it has a turn_runs record.
    static final String SOURCE = " FROM turns t JOIN chats c ON c.id=t.thread"
        + " LEFT JOIN turn_runs r ON r.thread=t.thread AND r.seq=t.seq"
        + " WHERE t.role='user' AND t.seq BETWEEN 1 AND c.n AND length(coalesce(r.job,t.startJob))>0"
        + " AND NOT EXISTS(SELECT 1 FROM room_agents a WHERE a.thread=t.thread)"
        + " AND NOT EXISTS(SELECT 1 FROM room_turns x WHERE x.thread=t.thread)"
        + " AND NOT EXISTS(SELECT 1 FROM room_orders o WHERE o.thread=t.thread)";
    static final String LIST = "SELECT t.thread,coalesce(r.job,t.startJob),t.seq,substr(c.title,1,72),"
        + "substr(t.body,1,128),c.updated,t.rowid" + SOURCE + " AND t.rowid<? ORDER BY t.rowid DESC LIMIT 41";
    static final String LOOKUP = "SELECT r.status" + SOURCE
        + " AND t.thread=? AND t.seq=? AND coalesce(r.job,t.startJob)=?";
    public record Target(int widget, String thread, String job, int seq, String ticket) {
        String anchor(){return seq+"/activity";}
    }
    static String identity(int id){
        if(id<=0)throw new IllegalArgumentException();
        return "vivy-widget://task/"+id;
    }
    static String fresh(){return UUID.randomUUID().toString();}
    static Target resolve(Target stored,boolean placed,String action,String data,String ticket){
        if(stored==null || !placed || stored.widget()<=0 || !ACTION.equals(action)
            || !identity(stored.widget()).equals(data) || !TaskNotice.matches(stored.ticket(),ticket))return null;
        return stored;
    }
}
