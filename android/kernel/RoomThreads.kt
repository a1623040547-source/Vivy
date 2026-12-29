package app.vivy.android

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject

internal class RoomThreads(private val db:SQLiteDatabase) {
    fun agentId(owner:String,create:Boolean):String? {
        if(create)db.execSQL("INSERT OR IGNORE INTO room_agents VALUES(?,?)",
            arrayOf(owner,java.util.UUID.randomUUID().toString()))
        return db.rawQuery("SELECT thread FROM room_agents WHERE scope=?",arrayOf(owner)).use{
            if(it.moveToFirst())it.getString(0) else null
        }
    }
    fun receipt(owner:String,sourceUid:String):JSONObject? =
            db.rawQuery("""SELECT b.thread,b.job,b.seq,u.body,r.status,f.body,
                (SELECT body FROM turn_public p WHERE p.thread=b.thread AND p.seq=b.seq AND p.job=b.job
                     AND p.item LIKE 'comment:%' ORDER BY rowid DESC LIMIT 1)
                FROM room_turns b JOIN room_agents a ON a.scope=b.scope AND a.thread=b.thread
                JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user'
                JOIN turn_runs r ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job
                LEFT JOIN turns f ON f.thread=b.thread AND f.seq=b.seq+1 AND f.role='assistant'
                WHERE b.scope=? AND b.origin=?""",arrayOf(owner,sourceUid)).use { row ->
                if(!row.moveToFirst())null else JSONObject().put("sourceUid",sourceUid)
                    .put("thread",row.getString(0)).put("job",row.getString(1)).put("seq",row.getInt(2))
                    .put("goal",row.getString(3)).put("status",row.getString(4))
                    .put("text",row.getString(5).orEmpty()).put("comment",row.getString(6).orEmpty())
            }
}
