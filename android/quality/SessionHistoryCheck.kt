package app.vivy.android

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject

fun sessionHistoryCheck(): Boolean = SQLiteDatabase.create(null).use { db ->
    db.execSQL("CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT,PRIMARY KEY(thread,seq))")
    fun add(chat: String, seq: Int, role: String, body: String) =
        db.execSQL("INSERT INTO turns VALUES(?,?,?,?)", arrayOf(chat, seq, role, body))
    add("a", 1, "user", "分支 test/one")
    add("a", 2, "assistant", "确认")
    add("a", 3, "notice", "test/notice")
    add("a", 4, "assistant", "分支 Test/two")
    add("a", 5, "user", "test/new")
    add("b", 2, "user", "test/private")
    db.execSQL("ALTER TABLE turns ADD COLUMN recordedAt TEXT")
    val history = ConversationHistory(db, "a", 4)
    fun page(args: String) = history.currentMessages(JSONObject(args))
    val latest = page("{query:'test/',limit:1}")
    check(latest.getJSONArray("messages").getJSONObject(0).getInt("seq") == 4)
    check(page("{query:'test/',speaker:'user',limit:1}").getJSONArray("messages").getJSONObject(0).getInt("seq")==1)
    val prior = page("{query:'test/',before:${latest.getInt("before")}}")
    check(!prior.getBoolean("more") && prior.getJSONArray("messages").length() == 1)
    check(prior.getJSONArray("messages").getJSONObject(0).getInt("seq") == 1)
    check(page("{query:'分支'}").getJSONArray("messages").length() == 2)
    check(page("{}").getJSONArray("messages").length() == 3)
    val rows = page("{seq:4,around:2,length:3}").getJSONArray("messages")
    check(rows.length() == 2 && rows.getJSONObject(0).getString("text") == "确认")
    val part = rows.getJSONObject(1)
    val rest = page("{seq:4,offset:${part.getInt("next")}}").getJSONArray("messages").getJSONObject(0)
    check(part.getString("text") + rest.getString("text") == "分支 Test/two")
    listOf("{speaker:'other'}","{thread:'b'}", "{path:'history/b'}", "{action:'tasks'}", "{seq:5}", "{seq:1,query:'a'}").all {
        runCatching { page(it) }.exceptionOrNull() is IllegalArgumentException
    }
}
