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
            "SELECT seq,role,body FROM turns WHERE thread=? AND seq<=? AND role!='notice'"
                + " ORDER BY seq DESC LIMIT 60",
            new String[] {reader, "" + end})) {
      while (c.moveToNext()) {
        String role = c.getString(1), body = c.getString(2);
        if (notice(role, body)) continue;
        JSONObject row =
            new JSONObject().put("seq", c.getInt(0)).put("role", role).put("text", body);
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
  JSONObject currentMessages(JSONObject q) throws JSONException {
    boolean single = q.has("seq");
    for (java.util.Iterator<String> keys = q.keys(); keys.hasNext();) {
      String key = keys.next();
      Object value = q.get(key);
      if (!single && key.equals("speaker") && ("user".equals(value) || "assistant".equals(value))) continue;
      if (!single && key.equals("query") && value instanceof String) continue;
      if (!key.matches(single ? "seq|around|length|offset" : "before|limit")
          || !(value instanceof Integer) || (int)value < (key.matches("around|offset") ? 0 : 1))
        throw new IllegalArgumentException();
    }
    if (single) return read(q, reader, end);
    return search(new JSONObject(q.toString()).put("action", "search"), reader, end);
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
    if (stop < body.length()) out.put("next", stop);
    if (start != 0 || stop != body.length()) out.put("truncated", true);
    return out;
  }

  private JSONObject read(JSONObject q, String source, int upto) throws JSONException {
    int seq = q.getInt("seq");
    if (seq < 1 || seq > upto) throw new IllegalArgumentException("Outside this history file");
    int radius = Math.max(0, Math.min(4, q.optInt("around")));
    int length = Math.max(1, Math.min(6000, q.optInt("length", 6000)));
    JSONArray rows = new JSONArray();
    try (Cursor c =
        db.rawQuery(
            "SELECT seq,role,body FROM turns WHERE thread=? AND seq BETWEEN ? AND ? ORDER BY seq",
            new String[] {
              source, "" + Math.max(1, seq - radius), "" + Math.min(upto, seq + radius)
            })) {
      while (c.moveToNext()) {
        if (notice(c.getString(1), c.getString(2))) continue;
        if (c.getInt(0) == seq) rows.put(excerpt(c, q.optInt("offset"), length));
        else rows.put(excerpt(c, 0, 240));
      }
    }
    return new JSONObject().put("messages", rows);
  }

  private JSONObject search(JSONObject q, String source, int upto) throws JSONException {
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
    try (Cursor c =
        db.rawQuery(
            "SELECT seq,role,body,instr(lower(body),lower(?)) FROM turns"
                + " WHERE thread=? AND seq<? AND role!='notice'" + speaker + " AND instr(lower(body),lower(?))>0"
                + " ORDER BY seq DESC LIMIT ?",
            new String[] {query, source, "" + before, query, "" + (limit + 17)})) {
      while (c.moveToNext()) {
        if (++scanned == limit + 17) {
          next = c.getInt(0) + 1;
          break;
        }
        String body = c.getString(2);
        if (notice(c.getString(1), body)) continue;
        int match = body.offsetByCodePoints(0, c.getInt(3) - 1);
        int length = q.has("action") && !query.isEmpty() ? 800 : 6000;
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
