package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.UUID;
import org.json.*;

/** Read-only views over the original rows. A reference grants one reader a fixed prefix. */
final class ConversationHistory {
  private static final String CURRENT = "history/current";
  private static final String PROJECT =
      " FROM chats c LEFT JOIN space_context s ON s.thread=c.id"
          + " LEFT JOIN space_context r ON r.thread=? WHERE c.id=? AND c.n>0"
          + " AND s.scope IS r.scope AND s.project IS r.project";

  static void open(SQLiteDatabase db) {
    TaskHistory.open(db);
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS history_links(reader TEXT,source TEXT,path TEXT UNIQUE,"
            + " title TEXT,upto INTEGER,PRIMARY KEY(reader,source))");
  }

  static void forget(SQLiteDatabase db, String id) {
    db.delete("turn_runs", "thread=?", new String[] {id});
    db.delete("task_history", "thread=?", new String[] {id});
    db.delete("history_links", "reader=? OR source=?", new String[] {id, id});
  }

  static int state(SQLiteDatabase db, String reader, String source) {
    if (reader.equals(source)) return -1;
    try (Cursor c =
        db.rawQuery(
            "SELECT EXISTS(SELECT 1 FROM history_links WHERE reader=? AND source=c.id)" + PROJECT,
            new String[] {reader, reader, source})) {
      return c.moveToFirst() ? c.getInt(0) : -1;
    }
  }

  // Called by the native chat menu only. New messages and title changes stay private.
  static void reference(SQLiteDatabase db, String reader, String source, boolean allow) {
    if (!allow) {
      db.delete("history_links", "reader=? AND source=?", new String[] {reader, source});
      return;
    }
    if (reader.equals(source)) throw new IllegalArgumentException();
    db.execSQL(
        "INSERT OR IGNORE INTO history_links(reader,source,path,title,upto)"
            + " SELECT ?,c.id,?,c.title,c.n"
            + PROJECT,
        new Object[] {reader, "history/" + UUID.randomUUID(), reader, source});
    if (state(db, reader, source) != 1) throw new IllegalArgumentException("Unavailable chat");
  }

  static boolean notice(String role, String body) {
    if (!"assistant".equals(role)) return "notice".equals(role);
    return body.equals("未收到可用的模型回复，请检查连接和模型配置。")
        || body.equals("未收到可用的模型回复，请检查连接和模型配置。 请确认模型支持该附件格式，重试时请重新选择附件。")
        || body.equals("Couldn’t get a response. Check the connection and model.")
        || body.equals(
            "Couldn’t get a response. Check the connection and model. Check model support and"
                + " reattach the file before retrying.")
        || body.startsWith("Service returned HTTP ")
            && body.matches(
                "Service returned HTTP [0-9]{3}(?: 请确认模型支持该附件格式，重试时请重新选择附件。| Check model support"
                    + " and reattach the file before retrying\\.)?");
  }

  private final SQLiteDatabase db;
  private final String reader;
  private final int end;

  ConversationHistory(SQLiteDatabase db, String reader, int end) {
    this.db = db;
    this.reader = reader;
    this.end = Math.max(0, end);
  }

  JSONArray window() throws JSONException {
    JSONArray rows = new JSONArray();
    int used = 0;
    try (Cursor c =
        db.rawQuery(
            "SELECT seq,role,body,recordedAt FROM turns WHERE thread=? AND seq<=? AND role!='notice'"
                + " ORDER BY seq DESC LIMIT 60",
            new String[] {reader, "" + end})) {
      while (c.moveToNext()) {
        String role = c.getString(1), body = c.getString(2);
        if (notice(role, body)) continue;
        JSONObject row =
            new JSONObject().put("seq", c.getInt(0)).put("role", role).put("text", body);
        if(!c.isNull(3))row.put("recordedAt",c.getString(3));
        int size = row.toString().length() + 1;
        if (size > 30000) {
          int first = 2000, last = body.length() - 2000;
          if (Character.isLowSurrogate(body.charAt(first))) first++;
          if (Character.isLowSurrogate(body.charAt(last))) last--;
          row.put("text", body.substring(0, first) + " […] " + body.substring(last))
              .put("total", body.length())
              .put("truncated", true);
          size = row.toString().length() + 1;
        }
        if (used + size > 89999) break;
        rows.put(row);
        used += size;
      }
    }
    return reverse(rows);
  }

  private static JSONArray reverse(JSONArray rows) throws JSONException {
    JSONArray ordered = new JSONArray();
    for (int i = rows.length() - 1; i >= 0; i--) ordered.put(rows.getJSONObject(i));
    return ordered;
  }

  // Validate scope and grant on every read, including path reuse after revocation.
  private static final String LINKS =
      " FROM history_links l JOIN chats c ON c.id=l.source"
          + " LEFT JOIN space_context s ON s.thread=l.source"
          + " LEFT JOIN space_context r ON r.thread=l.reader"
          + " WHERE l.reader=? AND c.n>=l.upto AND s.scope IS r.scope AND s.project IS r.project";

  private JSONObject files(JSONObject q) throws JSONException {
    int offset = Math.max(0, q.optInt("offset"));
    int limit = Math.max(1, Math.min(20, q.optInt("limit", 20)));
    JSONArray files = new JSONArray();
    if (offset == 0)
      files.put(
          new JSONObject().put("path", CURRENT).put("title", "Current chat").put("count", end));
    JSONObject page = new JSONObject().put("files", files);
    try (Cursor c =
        db.rawQuery(
            "SELECT l.path,l.title,l.upto" + LINKS + " ORDER BY l.rowid LIMIT ? OFFSET ?",
            new String[] {reader, "" + (limit + 1), "" + offset})) {
      for (int i = 0; c.moveToNext(); i++) {
        if (i == limit) return page.put("next", offset + limit);
        files.put(
            new JSONObject()
                .put("path", c.getString(0))
                .put("title", c.getString(1))
                .put("count", c.getInt(2)));
      }
    }
    return page;
  }

  // The native model never receives the linked-chat or task-detail interface.
  private static void validate(JSONObject q) throws JSONException {
    boolean single = q.has("seq");
    for (java.util.Iterator<String> keys = q.keys(); keys.hasNext();) {
      String key = keys.next();
      Object value = q.get(key);
      if (!single && key.equals("speaker") && ("user".equals(value) || "assistant".equals(value))) continue;
      if (!single && (key.equals("since") || key.equals("until")) && value instanceof String) continue;
      if (!single && key.equals("query") && value instanceof String) continue;
      if (!key.matches(single ? "seq|around|length|offset" : "before|limit")
          || !(value instanceof Integer) || (int)value < (key.matches("around|offset") ? 0 : 1))
        throw new IllegalArgumentException();
    }
  }

  JSONObject currentMessages(JSONObject q) throws JSONException {
    validate(q);
    // A room cannot fall back to unrestricted chat recall if a caller loses its scope.
    try(Cursor schema=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='room_agents'",new String[0])){
      if(schema.moveToFirst())try(Cursor owner=db.rawQuery("SELECT 1 FROM room_agents WHERE thread=?",new String[]{reader})){
        if(owner.moveToFirst())return unavailable();
      }
    }
    if (q.has("seq")) return read(q, reader, end);
    return search(new JSONObject(q.toString()).put("action", "search"), reader, end);
  }


  // Apply provenance before LIMIT, offsets, speaker filters or neighboring excerpts.
  private record RoomFilter(String[] caller) {
    private static final String PREFIX =
        "WITH visible AS (SELECT m.thread,m.seq,m.role,m.body,m.recordedAt FROM turns m "
        +"JOIN room_turns active ON active.thread=m.thread AND active.scope=? AND active.thread=? "
        +"AND active.seq=? AND active.job=? AND active.origin=? "
        +"JOIN room_agents a ON a.thread=m.thread AND a.scope IN (active.scope,active.scope||'/concurrent') "
        +"JOIN turns caller ON caller.thread=m.thread AND caller.seq=active.seq AND caller.role='user' "
        +"AND caller.startJob=active.job AND caller.startProject=? "
        +"JOIN room_turns b ON b.thread=m.thread AND b.scope=active.scope "
        +"AND b.job=CASE m.role WHEN 'user' THEN m.startJob WHEN 'assistant' THEN m.replyJob END "
        +"JOIN turns u ON u.thread=m.thread AND u.seq=b.seq AND u.startJob=b.job AND u.role='user' "
        +"AND u.startProject=caller.startProject WHERE m.seq<active.seq AND "
        +"((m.role='user' AND m.seq=b.seq) OR (m.role='assistant' AND m.seq>b.seq))) ";

    String relation(){return caller==null?"turns":"visible";}

    Cursor query(SQLiteDatabase db,String sql,String[] args) {
      if(caller==null)return db.rawQuery(sql,args);
      String[] all=java.util.Arrays.copyOf(caller,caller.length+args.length);
      System.arraycopy(args,0,all,caller.length,args.length);
      return db.rawQuery(PREFIX+sql,all);
    }
  }

  // Only the host supplies the caller and its mounted project. Neither a thread ID nor
  // a task receipt on its own confers read access to a room.
  JSONObject roomMessages(JSONObject request,String scope,JSONObject task,String project) throws JSONException {
    if(request.has("job") && request.has("origin"))throw new IllegalArgumentException();
    String selector=request.has("job")?"job":"origin";
    JSONObject q=new JSONObject(request.toString());
    Object key=q.remove(selector);
    validate(q);
    if(key!=null && (q.has("since") || q.has("until")))throw new IllegalArgumentException();
    String target=task.optString("targetId");
    if(scope==null || scope.isEmpty() || !task.optBoolean("roomForeground")
        || !scope.equals(task.optString("roomOwner")) || target.isEmpty()
        || !reader.equals(task.optString("thread")))return unavailable();
    if(key==null){
      RoomFilter filter=new RoomFilter(new String[]{scope,reader,""+(end+1),task.optString("taskId"),
          task.optString("roomOrigin"),project});
      if(q.has("seq"))return read(q,reader,end,filter);
      return search(q.put("action","search"),reader,end,filter);
    }
    if(!(key instanceof String id) || id.isBlank() || id.length()>260)throw new IllegalArgumentException();
    // The query selects the original user row, plus only its bound terminal reply.
    // Orders own the first pair in a dedicated execution chat. Foreground replies
    // may arrive after newer turns and therefore require an explicit replyJob.
    String sql="WITH candidate AS ("
        +"SELECT b.job,b.origin,b.thread,b.seq,NULL target,NULL source,NULL goal FROM room_turns b "
        +"JOIN room_agents a ON a.thread=b.thread AND a.scope IN (b.scope,b.scope||'/concurrent') "
        +"WHERE b.scope=? AND b."+selector+"=? "
        +"UNION ALL SELECT job,origin,thread,1,target,source,goal FROM room_orders "
        +"WHERE room=? AND "+selector+"=? AND state='accepted' AND target IS NOT NULL AND source IS NOT NULL) "
        +"SELECT m.seq,m.role,m.body,b.job,b.origin,b.target,b.source,r.status,instr(lower(m.body),lower(?)),m.recordedAt "
        +"FROM candidate b JOIN turn_runs r ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job "
        +"JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user' AND u.startJob=b.job "
        +"JOIN turns m ON m.thread=b.thread AND (m.seq=b.seq OR (m.role='assistant' AND m.seq>b.seq AND "
        +"((b.target IS NULL AND m.replyJob=b.job) OR (b.target IS NOT NULL AND m.seq=2 AND (m.replyJob IS NULL OR m.replyJob=b.job))))) "
        +"JOIN room_turns active ON active.scope=? AND active.thread=? AND active.seq=? AND active.job=? AND active.origin=? "
        +"JOIN room_agents owner ON owner.thread=active.thread AND owner.scope IN (active.scope,active.scope||'/concurrent') "
        +"JOIN turns caller ON caller.thread=active.thread AND caller.seq=active.seq AND caller.role='user' AND caller.startJob=active.job "
        +"LEFT JOIN space_context s ON s.thread=b.thread LEFT JOIN space_context t ON t.thread=active.thread "
        +"WHERE (SELECT count(*) FROM candidate)=1 AND s.scope IS t.scope AND s.project IS t.project "
        +"AND u.startProject=? AND caller.startProject=u.startProject AND (b.target IS NULL OR u.body=b.goal) "
        +"AND (m.thread!=active.thread OR m.seq<active.seq) ORDER BY m.seq DESC";
    String query=q.optString("query").trim();
    if(query.length()>100)throw new IllegalArgumentException();
    int seq=q.optInt("seq"),radius=Math.min(4,q.optInt("around")),limit=Math.min(20,q.optInt("limit",8));
    int before=q.optInt("before",Integer.MAX_VALUE),next=0;
    boolean found=false;
    JSONArray rows=new JSONArray();
    JSONObject page=null;
    try(Cursor c=db.rawQuery(sql,new String[]{scope,id,scope,id,query,scope,reader,""+(end+1),
        task.optString("taskId"),task.optString("roomOrigin"),project})){
      while(c.moveToNext()){
        int n=c.getInt(0);
        String role=c.getString(1),body=c.getString(2),job=c.getString(3),origin=c.getString(4);
        boolean order=!c.isNull(5);
        String source=order?"room_order":"room_turn";
        String status=c.isNull(7)?"unknown":c.getString(7);
        if(page==null){
          if(order && (!target.equals(new JSONObject(c.getString(5)).optString("id"))
              || !orderSource(scope,origin,new JSONObject(c.getString(6)),project)))return unavailable();
          page=new JSONObject().put("job",job).put("origin",origin).put("source",source).put("status",status);
        }
        if(notice(role,body))continue;
        JSONObject row;
        if(seq>0){
          if(n==seq)found=true;
          if(Math.abs(n-seq)>radius)continue;
          row=n==seq?excerpt(c,q.optInt("offset"),Math.min(6000,q.optInt("length",6000))):excerpt(c,0,240);
        } else {
          if(n>=before || !role.equals(q.optString("speaker",role)) || c.getInt(8)==0)continue;
          if(rows.length()==limit){next=rows.getJSONObject(rows.length()-1).getInt("seq");break;}
          int match=body.offsetByCodePoints(0,c.getInt(8)-1);
          int length=query.isEmpty()?6000:800;
          row=excerpt(c,Math.max(0,Math.min(body.length()-length,match-length/2)),length);
          if(!query.isEmpty())row.put("match",match);
        }
        if(!row.has("recordedAt"))row.put("timestamp","unknown");
        rows.put(row.put("id",job+"/"+n).put("source",source).put("status",status));
      }
    }
    if(page==null || (seq>0 && !found))return unavailable();
    return page.put("messages",reverse(rows)).put("more",next!=0).put("before",next);
  }

  private boolean orderSource(String scope,String origin,JSONObject source,String project) {
    // RoomPort reservations carry an assignment, not a model-generated delegation slot.
    if(!source.has("sourceUid") && !source.has("thread") && !source.has("slot"))
      return source.opt("assignment") instanceof String;
    String uid=source.optString("sourceUid"), slot=source.optString("slot");
    if(uid.isEmpty() || slot.isEmpty() || !origin.equals(uid+"/"+slot))return false;
    try(Cursor c=db.rawQuery("SELECT 1 FROM room_turns b JOIN room_agents a ON a.thread=b.thread "
        +"AND a.scope IN (b.scope,b.scope||'/concurrent') JOIN turns u ON u.thread=b.thread AND u.seq=b.seq "
        +"AND u.role='user' AND u.startJob=b.job WHERE b.scope=? AND b.origin=? AND b.thread=? AND u.startProject=?",
        new String[]{scope,uid,source.optString("thread"),project})){
      return c.moveToFirst();
    }
  }

  private static JSONObject unavailable() throws JSONException {
    return new JSONObject().put("error","history_unavailable");
  }

  JSONObject query(JSONObject q) throws JSONException {
    if (q.has("thread") || q.has("id")) throw new IllegalArgumentException("Use a listed path");
    String action = q.optString("action", q.has("seq") ? "read" : "search");
    if ("list".equals(action)) return files(q);
    if ("tasks".equals(action)) {
      if (!CURRENT.equals(q.optString("path", CURRENT)))
        throw new IllegalArgumentException("Task details are private to this conversation");
      return TaskHistory.page(db, reader, end, q);
    }
    String path = q.optString("path", CURRENT), source = reader;
    int upto = end;
    if (!CURRENT.equals(path)) {
      try (Cursor c =
          db.rawQuery(
              "SELECT l.source,l.upto" + LINKS + " AND l.path=?", new String[] {reader, path})) {
        if (!c.moveToFirst()) throw new IllegalArgumentException("History file unavailable");
        source = c.getString(0);
        upto = c.getInt(1);
      }
    }
    JSONObject reply;
    if ("read".equals(action)) reply = read(q, source, upto);
    else if ("search".equals(action)) reply = search(q, source, upto);
    else throw new IllegalArgumentException("Use list, read or search");
    return reply.put("path", path).put("count", upto);
  }

  // UTF-16 offsets match the JS worker. A page ending inside a pair returns both code units.
  private static JSONObject excerpt(Cursor c, int offset, int length) throws JSONException {
    String body = c.getString(2);
    int start = Math.max(0, Math.min(offset, body.length()));
    int stop = Math.min(body.length(), start + length);
    if (start > 0 && start < body.length() && Character.isLowSurrogate(body.charAt(start))) start--;
    if (stop < body.length() && Character.isLowSurrogate(body.charAt(stop))) stop++;
    JSONObject out =
        new JSONObject()
            .put("seq", c.getInt(0))
            .put("role", c.getString(1))
            .put("text", body.substring(start, stop))
            .put("offset", start)
            .put("total", body.length());
    int time=c.getColumnIndex("recordedAt");
    if(time>=0 && !c.isNull(time))out.put("recordedAt",c.getString(time));
    if (stop < body.length()) out.put("next", stop);
    if (start != 0 || stop != body.length()) out.put("truncated", true);
    return out;
  }

  private JSONObject read(JSONObject q, String source, int upto) throws JSONException {
    return read(q,source,upto,new RoomFilter(null));
  }

  private JSONObject read(JSONObject q,String source,int upto,RoomFilter filter) throws JSONException {
    int seq = q.getInt("seq");
    if (seq < 1 || seq > upto) throw new IllegalArgumentException("Outside this history file");
    int radius = Math.max(0, Math.min(4, q.optInt("around")));
    int length = Math.max(1, Math.min(6000, q.optInt("length", 6000)));
    JSONArray rows = new JSONArray();
    try (Cursor c =
        filter.query(db,
            "SELECT seq,role,body,recordedAt FROM "+filter.relation()+" WHERE thread=? AND seq BETWEEN ? AND ? ORDER BY seq",
            new String[] {
              source, "" + Math.max(1, seq - radius), "" + Math.min(upto, seq + radius)
            })) {
      while (c.moveToNext()) {
        if (notice(c.getString(1), c.getString(2))) continue;
        if (c.getInt(0) == seq) rows.put(excerpt(c, q.optInt("offset"), length));
        else rows.put(excerpt(c, 0, 240));
      }
    }
    if(filter.caller!=null){
      for(int i=0;i<rows.length();i++)if(rows.getJSONObject(i).getInt("seq")==seq)
        return new JSONObject().put("messages",rows);
      return unavailable();
    }
    return new JSONObject().put("messages", rows);
  }

  private JSONObject search(JSONObject q, String source, int upto) throws JSONException {
    return search(q,source,upto,new RoomFilter(null));
  }

  // Message stamps have second precision. Require an explicit offset so a later
  // change of the phone's time zone cannot move a historical boundary.
  private static java.time.Instant boundary(JSONObject q,String key) throws JSONException {
    if(!q.has(key))return null;
    String value=q.getString(key);
    if(!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}(:[0-9]{2})?(Z|[+-][0-9]{2}:[0-9]{2})"))
      throw new IllegalArgumentException();
    try { return java.time.OffsetDateTime.parse(value).toInstant(); }
    catch(java.time.DateTimeException invalid){throw new IllegalArgumentException(invalid);}
  }

  private JSONObject search(JSONObject q,String source,int upto,RoomFilter filter) throws JSONException {
    java.time.Instant since=boundary(q,"since"), until=boundary(q,"until");
    if(since!=null && until!=null && !since.isBefore(until))throw new IllegalArgumentException();
    boolean timed=since!=null || until!=null;
    int before = Math.max(1, Math.min(upto + 1, q.optInt("before", upto + 1)));
    int limit = Math.max(1, Math.min(20, q.optInt("limit", 8)));
    String query = q.optString("query", "").trim();
    if (query.length() > 100) throw new IllegalArgumentException("Use a shorter search string.");
    JSONArray rows = new JSONArray();
    int used = 0, next = 0, scanned = 0;
    String speaker = switch(q.optString("speaker")){
      case "user" -> " AND role='user'";
      case "assistant" -> " AND role='assistant'";
      default -> "";
    };
    String range="";
    java.util.ArrayList<String> args=new java.util.ArrayList<>();
    args.add(query);
    args.add(source);
    args.add(""+before);
    if(since!=null){
      range+=" AND julianday(recordedAt)>=julianday(?)";
      args.add(since.toString());
    }
    if(until!=null){
      range+=" AND julianday(recordedAt)<julianday(?)";
      args.add(until.toString());
    }
    args.add(query);
    args.add(""+(limit+17));
    try (Cursor c =
        filter.query(db,
            "SELECT seq,role,body,instr(lower(body),lower(?)),recordedAt FROM "+filter.relation()
                + " WHERE thread=? AND seq<? AND role!='notice'" + speaker + range + " AND instr(lower(body),lower(?))>0"
                + " ORDER BY seq DESC LIMIT ?",
            args.toArray(new String[0]))) {
      while (c.moveToNext()) {
        if (++scanned == limit + 17) {
          next = c.getInt(0) + 1;
          break;
        }
        String body = c.getString(2);
        if (notice(c.getString(1), body)) continue;
        int match = body.offsetByCodePoints(0, c.getInt(3) - 1);
        int length = timed || (q.has("action") && !query.isEmpty()) ? 800 : 6000;
        int from = Math.max(0, Math.min(body.length() - length, match - length / 2));
        JSONObject row = excerpt(c, from, length);
        if (!query.isEmpty()) row.put("match", match);
        used += row.toString().length();
        if (rows.length() == limit || used > 42000) {
          next = rows.getJSONObject(rows.length() - 1).getInt("seq");
          break;
        }
        rows.put(row);
      }
    }
    return new JSONObject()
        .put("messages", reverse(rows))
        .put("more", next > 0)
        .put("before", next);
  }
}
