package app.vivy.android

import android.text.format.DateUtils
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.util.Calendar

internal data class ChatRow(
    val id: String,
    val title: String,
    val updated: Long,
    val status: String,
    val directory: String, val pinned:Boolean, val excerpt:String, val count:Int, val project:String="", val clock:String="",
    val distinction:String=""
) {
    val rowKey get() = "chat:$id"
    fun subtitle(zh: Boolean) = when (status) {
        "Running" -> if (zh) "进行中" else "Working"
        "Ready" -> if (zh) "可继续" else "Ready to continue"
        "Interrupted", "Paused" -> if (zh) "已暂停" else "Paused"
        "Waiting" -> if (zh) "等待回复" else "Awaiting reply"
        "Review required" -> if (zh) "等待审核" else "Needs review"
        "Awaiting evidence" -> if (zh) "等待实测" else "Needs a live check"
        else -> ""
    }
}

internal const val CHAT_PAGE=64

/** A screen-owned projection. No task contexts, project sources, media or messages in the index. */
internal class ChatDirectory(private val navigation:CoroutineScope) {
    // The drawer may close before SQLite returns. Invalidate from its parent,
    // and never apply a second tap based on a stale row during that round trip.
    private val writing=mutableSetOf<String>()
    var pinRefresh by mutableStateOf(false)
        private set
    fun pin(s:ChatScreen,row:ChatRow,zh:Boolean) {
        if (!s.current() || !writing.add(row.id)) return
        navigation.launch {
            try {
                withContext(Dispatchers.IO) { s.host.sessions.pin(row.id,!row.pinned) }
                pinRefresh=true
                s.host.sessions.changed()
            } catch (cancel:kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_:Exception) {
                if (s.current()) s.host.message(if(zh)"未能保存置顶状态" else "Could not update pin")
            } finally {
                writing.remove(row.id)
            }
        }
    }

    private data class Stamp(val locale:java.util.Locale,val revision:Int,val space:Int,val day:Long)
    private var stamp:Stamp?=null
    private var headers=emptyList<ChatRow>()
    private var complete=false
    private var excerpts=emptyMap<String,String>()
    var limit by mutableIntStateOf(CHAT_PAGE)
    var filter by mutableStateOf("")
    var groups by mutableStateOf<Map<String,List<ChatRow>>>(emptyMap())
    var loaded by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var more by mutableStateOf(false)
    var nearEnd by mutableStateOf(emptySet<String>())
    val resetSearch get()=filter.isEmpty() && lastFilter.isNotEmpty()
    private var lastFilter=""
    private var lastLimit=0

    suspend fun refresh(s:ChatScreen,locale:java.util.Locale,revision:Int,space:Int) {
        val midnight=Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)
        }
        val key=Stamp(locale,revision,space,midnight.timeInMillis)
        val same=stamp==key
        val query=filter.trim()
        val count=limit
        fun current()=s.current() && s.host.sessions.observe()==revision &&
            s.host.space.observe()==space && filter.trim()==query && limit==count
        if(same && !failed && lastFilter==query && lastLimit==count)return
        val zh=locale.language=="zh"
        val previous=if(same)headers else emptyList()
        val done=same && complete
        val snippets=if(same)excerpts.toMutableMap() else mutableMapOf()
        try {
            val result=withContext(Dispatchers.IO) {
                val db=s.host.versions.db
                val rows=previous.toMutableList()
                fun ChatRow.matchesQuery() = query.isEmpty() || title.contains(query,true) ||
                    directory.contains(query,true) || project.contains(query,true)
                val seen=HashSet<String>()
                val matchesPage=ArrayList<ChatRow>()
                val ambiguous=mutableSetOf<String>()
                val projects=mutableMapOf<String,String>()
                var multi=false
                var scanned=0
                var end=done
                val names=mutableMapOf(WorkspacePath.HOST to s.spec.title)
                val shared by lazy { s.host.space.sharedScope() }
                // Consume cached headers first. A broad search can end after its
                // lookahead row. Grow sparse searches geometrically so repeated
                // SQLite OFFSET scans still skip only O(n) rows in total.
                var batch=CHAT_PAGE+1
                while(true) {
                    coroutineContext.ensureActive()
                    while(scanned<rows.size) {
                        val row=rows[scanned++]
                        if(!seen.add(row.id)) continue
                        if(row.directory!=rows.first().directory) multi=true
                        if(projects.getOrPut(row.project) { row.directory }!=row.directory)
                            ambiguous.add(row.project)
                        if(row.matchesQuery()) matchesPage.add(row)
                        if(matchesPage.size>count) break
                    }
                    if(end || matchesPage.size>count) break
                    val before=rows.size
                    db.rawQuery(CHAT_HEADERS,arrayOf(batch.toString(),before.toString())).use { c ->
                        while(c.moveToNext()) {
                            coroutineContext.ensureActive()
                            val path=WorkspacePath.resolve(s.host.space.chatPath(c.getString(0),c.getString(5).orEmpty()))
                            val project=names.getOrPut(path.mount){
                                val scope=if(path.local())WorkspacePath.DEVICE else shared
                                scope.takeIf { it.isNotEmpty() }?.let { SpaceHistory(db,it).projectTitle(path.project) }
                                    ?: if(zh)"工程不可用" else "Unavailable project"
                            }
                            val name=if(path.root.isEmpty())project else "$project · ${path.leaf()}"
                            rows.add(ChatRow(c.getString(0),c.getString(1),c.getLong(2),c.getString(4).orEmpty(),
                                path.path,c.getInt(6)!=0,"",c.getInt(3),name))
                        }
                    }
                    end=rows.size-before<batch
                    if(query.isNotEmpty()) batch*=2
                }
                val matches=matchesPage.map { row ->
                    if(row.project !in ambiguous) row else {
                        val context=WorkspacePath.resolve(row.directory).project.substringAfterLast('.')
                        if(context.isBlank()) row else row.copy(project=row.project+" · "+context)
                    }
                }
                val page=matches.take(count)
                val collisions=matches.groupBy { it.title.take(18) }.filterValues { it.size>1 }
                val time=java.text.SimpleDateFormat("HH:mm:ss",locale)
                val hints=collisions.mapValues { (_,group) ->
                    val folders=group.map { it.directory }.distinct().size
                    if(folders==1) for(chat in group) {
                        coroutineContext.ensureActive()
                        snippets.getOrPut(chat.id) {
                            db.rawQuery("SELECT substr(body,1,256) FROM turns WHERE thread=? AND role='user' ORDER BY seq DESC LIMIT 1",
                                arrayOf(chat.id)).use { if(it.moveToFirst())it.getString(0).replace(WHITESPACE," ").trim() else "" }
                        }
                    }
                    group.map { snippets[it.id].orEmpty() }.reduce { a,b -> a.commonPrefixWith(b) } to folders
                }
                val chats=page.map { chat ->
                    val hint = hints[chat.title.take(18)] ?: return@map chat.copy(excerpt = if(multi)chat.project else "")
                    val (prefix, folders) = hint
                    val difference = snippets[chat.id].orEmpty().removePrefix(prefix).trim()
                    val snippet = when {
                        folders > 1 -> ""
                        difference.isNotEmpty() -> (if (prefix.isNotEmpty()) "…" else "") + difference
                        chat.count == 0 -> if (zh) "草稿" else "Draft"
                        zh -> "${chat.count} 条消息"
                        chat.count == 1 -> "1 message"
                        else -> "${chat.count} messages"
                    }
                    chat.copy(clock = time.format(java.util.Date(chat.updated)),
                        excerpt = chat.project, distinction = snippet)
                }
                val today=midnight.timeInMillis
                midnight.add(Calendar.DAY_OF_YEAR,-1)
                val yesterday=midnight.timeInMillis
                midnight.add(Calendar.DAY_OF_YEAR,-6)
                val lastWeek=midnight.timeInMillis
                val sections=chats.groupBy {
                    when {
                        it.pinned -> if (zh) "置顶" else "Pinned"
                        it.updated >= today -> if (zh) "今天" else "Today"
                        it.updated >= yesterday -> if (zh) "昨天" else "Yesterday"
                        it.updated >= lastWeek -> if (zh) "过去 7 天" else "Previous 7 days"
                        else -> DateUtils.formatDateTime(s.host, it.updated,
                            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_NO_MONTH_DAY)
                    }
                }
                Page(rows,end,sections,matches.size>count,chats.takeLast(12).map { it.rowKey }.toSet())
            }
            if(!current())return
            headers=result.headers; complete=result.complete; excerpts=snippets
            groups=result.groups;more=result.more;nearEnd=result.nearEnd
            stamp=key;lastFilter=query;lastLimit=count;failed=false
        } catch(e:kotlinx.coroutines.CancellationException) {
            throw e
        } catch(e:Exception) {
            if(!current())return
            if(!same || lastFilter!=query) {
                groups=emptyMap()
                more=false
                stamp=null
            }
            failed=true
        }
        pinRefresh=false
        loaded=true
    }
    private data class Page(val headers:List<ChatRow>,val complete:Boolean,val groups:Map<String,List<ChatRow>>,
        val more:Boolean,val nearEnd:Set<String>)
}

private val WHITESPACE=Regex("""\s+""")
// Preserve the original pin, timestamp and rowid tie-break order. Page before joining status.
private const val CHAT_HEADERS="""
WITH pins AS (SELECT thread FROM chat_state WHERE k='pin' AND thread IS NOT NULL),
page AS (
 SELECT * FROM (SELECT id,title,updated,n,1 pinned,rowid AS pos FROM chats WHERE id NOT IN (SELECT thread FROM room_agents) AND id IN pins ORDER BY updated DESC,rowid DESC LIMIT -1)
 UNION ALL
 SELECT * FROM (SELECT id,title,updated,n,0 pinned,rowid AS pos FROM chats WHERE id NOT IN (SELECT thread FROM room_agents) AND id NOT IN pins ORDER BY updated DESC,rowid DESC LIMIT -1)
 LIMIT ? OFFSET ?
)
SELECT p.id,p.title,p.updated,p.n,cs.v,sc.project,p.pinned FROM page p
 LEFT JOIN space_context sc ON sc.thread=p.id
 LEFT JOIN chat_state cs ON cs.thread=p.id AND cs.k='chat.status'
 ORDER BY p.pinned DESC,p.updated DESC,p.pos DESC
"""
