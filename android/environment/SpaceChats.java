package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.util.UUID;
import org.json.*;

/** Export only visible transcript rows. An imported task is never executable. */
final class SpaceChats {
  private SpaceChats() {}

  private static void link(Main a, SpaceHistory h, SpaceHistory.Entry e) {
    a.versions.db.execSQL(
        "INSERT OR REPLACE INTO space_chats VALUES(?,?,?,?)",
        new Object[] {h.scope, a.thread, e.item, e.rev});
  }

  static void publish(Main a, SpaceHistory h) throws Exception {
    SQLiteDatabase db = a.versions.db;
    db.beginTransaction();
    try {
      String name, item = "chat/" + UUID.randomUUID(), base = "";
      try (Cursor c =
          db.rawQuery(
              "SELECT title,item,rev FROM chats LEFT JOIN space_chats ON thread=chats.id AND"
                  + " scope=? WHERE chats.id=?",
              new String[] {h.scope, a.thread})) {
        if (!c.moveToFirst()) throw new IOException();
        name = c.getString(0);
        if (!c.isNull(1)) {
          item = c.getString(1);
          base = c.getString(2);
        }
      }
      JSONArray turns = new JSONArray();
      int budget = 1550000;
      try (Cursor c =
          db.rawQuery(
              "SELECT role,body FROM turns WHERE thread=? ORDER BY seq", new String[] {a.thread})) {
        while (c.moveToNext()) {
          String text = c.getString(1);
          if ((budget -= text.length()) < 0 || turns.length() >= 10000) throw new IOException();
          String role = c.getString(0);
          boolean notice = ConversationHistory.notice(role, text);
          JSONObject message =
              new JSONObject().put("role", notice ? "assistant" : role).put("text", text);
          if (notice) message.put("kind", "notice");
          turns.put(message);
        }
      }
      JSONObject data =
          new JSONObject()
              .put("project", a.space.currentProject())
              .put("turns", turns)
              .put("status", a.task.optString("status", ""));
      link(a, h, h.save(item, name, data, base, ""));
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  static void open(Main a, SpaceHistory h, SpaceHistory.Entry e) throws Exception {
    SQLiteDatabase db = a.versions.db;
    JSONObject data = h.data(e);
    try (Cursor row =
        db.rawQuery(
            "SELECT thread FROM space_chats JOIN chats ON chats.id=thread WHERE scope=? AND rev=?"
                + " AND title=? AND n=?",
            new String[] {h.scope, e.rev, e.title, "" + data.getJSONArray("turns").length()})) {
      if (row.moveToFirst()) {
        a.sessions.open(row.getString(0));
        return;
      }
    }
    String project = data.getString("project");
    WorkspacePath path = WorkspacePath.resolve(project);
    if (path.local()) throw new IOException();
    if (!path.host()) h.one("app/" + path.project);
    String before = a.thread;
    a.sessions.importTranscript(data.getJSONArray("turns"), project);
    if (before.equals(a.thread)) return;
    db.execSQL("UPDATE chats SET title=? WHERE id=?", new Object[] {e.title, a.thread});
    link(a, h, e);
    a.sessions.restore();
    a.sessions.changed();
    a.restart();
  }
}
