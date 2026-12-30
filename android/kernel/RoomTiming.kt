package app.vivy.android

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.time.OffsetDateTime

/** A projection of durable dispatch, worker admission and saved reply, never a promise of delivery. */
internal data class RoomTiming(
    val sourceUid:String, val job:String, val target:String, val kind:String, val revision:Boolean,
    val queued:Long, val started:Long?, val replied:Long?, val status:String
) {
    companion object {
        private fun time(value:String?)=value?.let {
            runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
        }
        fun read(db:SQLiteDatabase,owner:String,mount:JSONObject):List<RoomTiming> {
            if(mount.optBoolean("unavailable") || mount.optString("id").isBlank())return emptyList()
            // Idle chat must not materialize a history window on each event.
            db.rawQuery("""SELECT 1 FROM room_orders o JOIN turn_runs r
                ON o.thread=r.thread AND r.seq=1 AND r.job=o.job
                WHERE o.room=? AND o.state='accepted' AND r.status='Running' LIMIT 1""",
                arrayOf(owner)).use { if(!it.moveToFirst())return emptyList() }
            val result=mutableListOf<RoomTiming>()
            db.rawQuery("""SELECT o.origin,o.job,o.source,o.target,o.state,r.status,u.recordedAt,f.recordedAt
                FROM room_orders o
                JOIN turn_runs r ON o.state='accepted' AND r.thread=o.thread AND r.seq=1 AND r.job=o.job
                JOIN turns u ON r.thread=u.thread AND u.seq=1 AND u.role='user' AND u.body=o.goal
                LEFT JOIN turns f ON f.thread=u.thread AND f.seq=2 AND f.role='assistant' AND (f.replyJob IS NULL OR f.replyJob=o.job)
                WHERE o.room=?
                AND NOT EXISTS(SELECT 1 FROM room_revisions v WHERE v.previous=o.job)
                ORDER BY o.rowid DESC LIMIT 96""",arrayOf(owner)).use { c->
                while(c.moveToNext()){
                    val source=runCatching{JSONObject(c.getString(2))}.getOrNull()?:continue
                    val submitted=source.optJSONObject("sourceMount")?:continue
                    if(submitted.optString("id")!=mount.optString("id") ||
                        submitted.optString("path")!=mount.optString("path"))continue
                    val uid=source.optString("sourceUid")
                    if(!source.has("queuedAtMs") || RoomWindow.requestedAt(db,owner,c.getString(0),source)==null)continue
                    val target=runCatching{JSONObject(c.getString(3)).getString("id")}.getOrNull()?:continue
                    val queued=source.optLong("queuedAtMs")
                    if(queued<=0 || target.isBlank())continue
                    val kind=when{
                        source.optString("mode")=="research" -> "research"
                        source.has("assignment") -> "document"
                        else -> "project"
                    }
                    result.add(RoomTiming(uid,c.getString(1),target,kind+"/"+source.optString("manualEffort"),source.has("revises"),
                        queued,time(c.getString(6)),time(c.getString(7)),c.getString(5)?:c.getString(4)))
                }
            }
            return result
        }
    }
}
