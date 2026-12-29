package app.vivy.android

import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** IO only. A room owns one immutable pair per foreground user message. */
internal object RoomComparisons {
    private const val BINDING = """ FROM room_turns b
        JOIN room_agents a ON a.thread=b.thread AND a.scope IN (b.scope,b.scope||'/concurrent')
        JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user' AND u.startJob=b.job
        JOIN turn_runs r ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job """
    private const val LOOKUP = """SELECT b.origin,b.thread,b.job,b.seq,c.source,c.digestA,c.digestB""" + BINDING +
        """JOIN room_comparisons c ON c.scope=b.scope AND c.origin=b.origin AND c.thread=b.thread AND c.job=b.job AND c.seq=b.seq
        WHERE b.scope=? AND u.startProject=? AND c.target=? AND """
    private data class Origin(val scope:String,val uid:String,val thread:String,val job:String,val seq:Int) {
        fun sent(h:Main)=RoomShares.sent(h,scope,uid).filter { it.thread==thread && it.kind=="IMAGE" }
        fun render(h:Main)=h.versions.db.rawQuery(
            "SELECT body FROM turn_public WHERE thread=? AND seq=? AND job=? AND item='render'",
            arrayOf(thread,seq.toString(),job)).use { if(it.moveToFirst())it.getString(0) else null }

        fun media(h:Main,o:JSONObject):File {
            val ref=o.getString("reference")
            val version=o.getString("version")
            if(ref.startsWith("sent:")){
                val entry=sent(h).single { ref=="sent:$uid/${it.position}" && it.sha==version }
                return RoomShares.sentFile(h,scope,uid,entry)
            }
            check(ref=="render:$version" && render(h)==version)
            return renderCacheFile(h,version)
        }
    }

    private data class Pairing(val from:Origin,val source:JSONObject,val a:String,val b:String) {
        fun item()=JSONObject().put("source",source).put("sourceUid",from.uid).put("status","available")
        fun checked(h:Main,side:String):File {
            require(side=="a" || side=="b")
            return from.media(h,source.getJSONObject(side)).also { check(digest(it)==if(side=="a")a else b) }
        }
    }

    private fun digest(file:File):String {
        val hash=MessageDigest.getInstance("SHA-256")
        val size=file.length()
        check(size in 1L..64L*1024*1024)
        file.inputStream().use { input ->
            val buf=ByteArray(65536)
            var n=0L
            while(true){
                val count=input.read(buf)
                if(count<0)break
                n+=count
                check(n<=size)
                hash.update(buf,0,count)
            }
            check(n==size)
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    private fun location(h:Main):Array<String> {
        val target=h.space.target()
        check(!target.optBoolean("unavailable"))
        return arrayOf(SessionLog.id(h.space.projectInfo().optString("id")),target.getString("id"))
    }

    private fun lookup(h:Main,owner:String,id:String?=null,origin:String?=null):Pairing? {
        val (project,target)=location(h)
        val condition=if(id==null)"c.origin=?" else "c.id=?"
        return h.versions.db.rawQuery(LOOKUP+condition,arrayOf(owner,project,target,id?:requireNotNull(origin))).use {
            if(!it.moveToFirst())null else Pairing(Origin(owner,it.getString(0),it.getString(1),it.getString(2),it.getInt(3)),
                JSONObject(it.getString(4)),it.getString(5),it.getString(6))
        }
    }

    // Lists carry metadata only. Always re-open both images before enabling a decision.
    fun list(host:Main,owner:String,sourceUid:String):JSONArray = JSONArray().apply {
        runCatching { lookup(host,owner,origin=sourceUid) }.getOrNull()?.let { put(it.item()) }
    }
    fun read(host:Main,owner:String,id:String,revision:String):JSONObject? = runCatching {
        val pair=lookup(host,owner,id)?:return null
        check(pair.source.getString("revision")==revision)
        pair.checked(host,"a")
        pair.checked(host,"b")
        pair.item()
    }.getOrNull()

    private fun original(h:Main,owner:String,item:JSONObject):Pairing {
        val source=RoomComparison.freeze(item.getJSONObject("source"))
        val pair=checkNotNull(lookup(h,owner,source.getString("id")))
        check(pair.from.uid==item.getString("sourceUid") && pair.source.toString()==source.toString())
        return pair
    }
    fun file(h:Main,owner:String,item:JSONObject,side:String)=original(h,owner,item).checked(h,side)
    fun image(host:Main,owner:String,item:JSONObject,side:String):LocalMediaSource? =
        runCatching { LocalMediaSource.comparison(host,owner,JSONObject(item.toString()),side) }.getOrNull()
    fun answer(host:Main,owner:String,item:JSONObject,selected:String?):JSONObject? = runCatching {
        val pair=original(host,owner,item)
        pair.checked(host,"a")
        pair.checked(host,"b")
        RoomComparison.answer(owner,pair.from.uid,pair.source,selected)
    }.getOrNull()

    fun perform(h:Main,source:JSONObject?,active:()->Boolean):JSONObject {
        check(active())
        val task=h.task
        val from=Origin(task.getString("roomOwner"),task.getString("roomOrigin"),h.thread,task.getString("taskId"),TurnStore.seq(task))
        val (project,target)=location(h)
        check(project==SessionLog.id(task.optString("projectId")) && target==task.getString("targetId"))
        val db=h.versions.db
        fun bound()=db.rawQuery("SELECT 1"+BINDING+
            "WHERE b.scope=? AND b.origin=? AND b.thread=? AND b.seq=? AND b.job=? AND u.startProject=?",
            arrayOf(from.scope,from.uid,from.thread,from.seq.toString(),from.job,project)).use { it.moveToFirst() }
        check(bound())
        if(source==null) {
            val images=JSONArray()
            fun add(ref:String,version:String) {
                val entry=JSONObject().put("reference",ref).put("version",version)
                if(runCatching { from.media(h,entry).length() in 1L..64L*1024*1024 }.getOrDefault(false))images.put(entry)
            }
            from.sent(h).forEach { add("sent:${from.uid}/${it.position}",it.sha) }
            from.render(h)?.let { add("render:$it",it) }
            return JSONObject().put("images",images)
        }
        val frozen=RoomComparison.freeze(source)
        fun version(side:String):String {
            val option=frozen.getJSONObject(side)
            val hash=digest(from.media(h,option))
            if(option.getString("reference").startsWith("sent:"))check(hash==option.getString("version"))
            return hash
        }
        val pair=Pairing(from,frozen,version("a"),version("b"))
        val id=frozen.getString("id")
        db.beginTransaction()
        try {
            check(active() && bound())
            db.execSQL("""INSERT OR IGNORE INTO room_comparisons(scope,id,origin,thread,seq,job,target,source,digestA,digestB)
                VALUES(?,?,?,?,?,?,?,?,?,?)""",arrayOf(from.scope,id,from.uid,from.thread,from.seq,from.job,target,frozen.toString(),pair.a,pair.b))
            db.rawQuery("""SELECT 1 FROM room_comparisons WHERE scope=? AND id=? AND origin=? AND thread=? AND seq=?
                AND job=? AND target=? AND source=? AND digestA=? AND digestB=?""",
                arrayOf(from.scope,id,from.uid,from.thread,from.seq.toString(),from.job,target,frozen.toString(),pair.a,pair.b)).use {
                if(!it.moveToFirst())throw java.util.ConcurrentModificationException()
            }
            check(active())
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        RoomThreads.changed()
        return JSONObject().put("status","published").put("id",id).put("revision",frozen.getString("revision"))
            .put("presentation","Room provides the comparison and reply controls after your message. Introduce it in prose without duplicating the choices.")
            .put("answered",false)
    }
}
