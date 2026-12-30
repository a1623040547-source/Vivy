package app.vivy.android

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import org.json.JSONArray
import java.time.OffsetDateTime

/** A projection of durable dispatch, worker admission and saved reply, never a promise of delivery. */
internal data class RoomTiming(
    val sourceUid:String, val job:String, val target:String, val kind:String, val revision:Boolean,
    val queued:Long, val started:Long?, val replied:Long?, val status:String, val phases:Phases?=null
) {
    data class Phases(val execution:Long, val provider:Long, val coordination:Long, val unassigned:Long)
    companion object {
        // No event text leaves Core. Missing spans and pauses are not labor.
        fun phases(activity:String?,started:Long?,replied:Long?):Phases? {
            if(started==null || replied==null || replied<=started || activity.isNullOrBlank())return null
            val totals=runCatching{
                val log=JSONArray(activity)
                log.getJSONObject(log.length()-1).getJSONObject("totals")
            }.getOrNull()?:return null
            if(!totals.has("executionMs") && !totals.has("providerMs") && !totals.has("coordinationMs"))return null
            val local=totals.optLong("executionMs")
            val provider=totals.optLong("providerMs")
            val coordination=totals.optLong("coordinationMs")
            val elapsed=replied-started
            if(local !in 0..elapsed || provider !in 0..elapsed-local ||
                coordination !in 0..elapsed-local-provider)return null
            return Phases(local,provider,coordination,elapsed-local-provider-coordination)
        }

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
            db.rawQuery("""SELECT o.origin,o.job,o.source,o.target,o.state,r.status,u.recordedAt,f.recordedAt,
                CASE WHEN f.seq=2 AND length(r.activity)<=65536 THEN r.activity END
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
                    val started=time(c.getString(6))
                    val replied=time(c.getString(7))
                    result.add(RoomTiming(uid,c.getString(1),target,kind+"/"+source.optString("manualEffort"),source.has("revises"),
                        queued,started,replied,c.getString(5)?:c.getString(4),phases(c.getString(8),started,replied)))
                }
            }
            return result
        }
    }
}
