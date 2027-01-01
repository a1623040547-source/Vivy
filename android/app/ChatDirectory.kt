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
    val distinction:String="", val parent:String="", val parentTitle:String="",
    val depth:Int=0, val expandable:Boolean=false, val expanded:Boolean=false
) {
    val rowKey get() = "chat:$id"
    fun subtitle(context: android.content.Context) = when (status) {
        "Running" -> context.getString(R.string.vi_sidebar_working)
        "Ready" -> context.getString(R.string.vi_sidebar_ready)
        "Interrupted", "Paused" -> context.getString(R.string.vi_sidebar_paused)
        "Waiting" -> context.getString(R.string.vi_sidebar_awaiting)
        "Review required" -> context.getString(R.string.vi_sidebar_review)
        "Awaiting evidence" -> context.getString(R.string.vi_sidebar_evidence)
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
    fun pin(s:ChatScreen,row:ChatRow) {
        if (!s.current() || !writing.add(row.id)) return
        navigation.launch {
            try {
                withContext(Dispatchers.IO) { s.host.sessions.pin(row.id,!row.pinned) }
                pinRefresh=true
                s.host.sessions.changed()
            } catch (cancel:kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_:Exception) {
                if (s.current()) s.host.message(s.host.getString(R.string.vi_sidebar_pin_failed))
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
    private var relations:ChatRelations?=null
    var disclosure by mutableStateOf(emptyMap<String,Boolean>())
        private set
    private var applied=disclosure
    fun toggle(row:ChatRow) {
        disclosure=disclosure + (row.id to !(disclosure[row.id] ?: row.expanded))
    }

    suspend fun refresh(s:ChatScreen,locale:java.util.Locale,revision:Int,space:Int) {
        val midnight=Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)
        }
        val key=Stamp(locale,revision,space,midnight.timeInMillis)
        val same=stamp==key
        val query=filter.trim()
        val count=limit
        val opened=disclosure
        val active=s.host.thread
        fun current()=s.current() && s.host.sessions.observe()==revision &&
            s.host.space.observe()==space && filter.trim()==query && limit==count && disclosure==opened && active==s.host.thread
        if(same && !failed && lastFilter==query && lastLimit==count && opened==applied)return
        val previous=if(same)headers else emptyList()
        val done=same && complete
        val snippets=if(same)excerpts.toMutableMap() else mutableMapOf()
        try {
            val result=withContext(Dispatchers.IO) {
                val db=s.host.versions.db
                val tree=if(same)checkNotNull(relations) else ChatRelations.read(db,emptyList())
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
                fun header(c:android.database.Cursor):ChatRow {
                    val path=WorkspacePath.resolve(s.host.space.chatPath(c.getString(0),c.getString(5).orEmpty()))
                    val project=names.getOrPut(path.mount){
                        val scope=if(path.local())WorkspacePath.DEVICE else shared
                        scope.takeIf { it.isNotEmpty() }?.let { SpaceHistory(db,it).projectTitle(path.project) }
                            ?: s.host.getString(R.string.vi_sidebar_unavailable)
                    }
                    val name=if(path.root.isEmpty())project else "$project · ${path.leaf()}"
                    return ChatRow(c.getString(0),c.getString(1),c.getLong(2),c.getString(4).orEmpty(),
                        path.path,c.getInt(6)!=0,"",c.getInt(3),name)
                }
                // Consume cached headers first. A broad search can end after its
                // lookahead row. Grow sparse searches geometrically so repeated
                // SQLite OFFSET scans still skip only O(n) rows in total.
                var batch=CHAT_PAGE+1
                while(true) {
                    coroutineContext.ensureActive()
                    while(scanned<rows.size) {
                        val row=rows[scanned++]
                        if(!seen.add(row.id)) continue
                        if(tree.root(row.id)==null)continue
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
                            rows.add(header(c))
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
                        chat.count == 0 -> s.host.getString(R.string.vi_sidebar_draft)
                        chat.count == 1 -> s.host.getString(R.string.vi_sidebar_single_message)
                        else -> s.host.getString(R.string.vi_sidebar_message_count, chat.count)
                    }
                    chat.copy(clock = time.format(java.util.Date(chat.updated)),
                        excerpt = chat.project, distinction = snippet)
                }
                // Keep pin/recency ordering at the thread family level. An active,
                // pinned or matching child exposes its lineage even across pages.
                val byId=rows.associateBy { it.id }.toMutableMap()
                for(chat in chats)byId[chat.id]=chat
                val roots=linkedMapOf<String,ChatRow>()
                for(chat in chats)roots.putIfAbsent(checkNotNull(tree.root(chat.id)),chat)
                val forced=chats.filter { query.isNotEmpty() || it.pinned || it.id==active }.map { it.id }
                val expanded=tree.disclosure(forced,opened)
                // A filtered list contains matches and their parents, never unrelated siblings.
                val branches=if(query.isEmpty())tree.flatten(roots.keys,expanded) else tree.flatten(forced,emptySet())
                val missing=branches.map { it.id }.filterNot { it in byId }
                for(batchIds in missing.chunked(64)) {
                    coroutineContext.ensureActive()
                    val marks=batchIds.joinToString { "?" }
                    db.rawQuery(RELATED_HEADERS+" WHERE c.id IN ($marks) AND NOT EXISTS (SELECT 1 FROM room_agents WHERE thread=c.id)",
                        batchIds.toTypedArray()).use { c ->
                        while(c.moveToNext())header(c).let { byId[it.id]=it }
                    }
                }
                val families=branches.groupBy { tree.root(it.id) }
                val today=midnight.timeInMillis
                midnight.add(Calendar.DAY_OF_YEAR,-1)
                val yesterday=midnight.timeInMillis
                midnight.add(Calendar.DAY_OF_YEAR,-6)
                val lastWeek=midnight.timeInMillis
                val sections=roots.values.groupBy {
                    when {
                        it.pinned -> s.host.getString(R.string.vi_sidebar_pinned)
                        it.updated >= today -> s.host.getString(R.string.vi_sidebar_today)
                        it.updated >= yesterday -> s.host.getString(R.string.vi_sidebar_yesterday)
                        it.updated >= lastWeek -> s.host.getString(R.string.vi_sidebar_week)
                        else -> DateUtils.formatDateTime(s.host, it.updated,
                            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_NO_MONTH_DAY)
                    }
                }
                val visible=sections.mapValues { (_,representatives) ->
                    representatives.flatMap { first ->
                        val root=tree.root(first.id)
                        val family=families[root] ?: return@flatMap listOf(first)
                        family.mapNotNull { link ->
                            val item=byId[link.id] ?: return@mapNotNull null
                            val parent=byId[link.parent]
                            item.copy(parent=link.parent,parentTitle=parent?.title.orEmpty(),depth=link.depth,
                                expandable=query.isEmpty() && tree.hasChildren(link.id,link.depth),expanded=link.id in expanded,
                                excerpt=if(parent!=null && parent.directory!=item.directory)item.project else item.excerpt)
                        }
                    }
                }
                Page(rows,end,visible,matches.size>count,visible.values.flatten().takeLast(12).map { it.rowKey }.toSet(),tree)
            }
            if(!current())return
            relations=result.tree;applied=opened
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
        val more:Boolean,val nearEnd:Set<String>,val tree:ChatRelations)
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


private const val RELATED_HEADERS="""
SELECT c.id,c.title,c.updated,c.n,cs.v,sc.project,
 EXISTS(SELECT 1 FROM chat_state WHERE thread=c.id AND k='pin')
 FROM chats c LEFT JOIN space_context sc ON sc.thread=c.id
 LEFT JOIN chat_state cs ON cs.thread=c.id AND cs.k='chat.status'
"""
