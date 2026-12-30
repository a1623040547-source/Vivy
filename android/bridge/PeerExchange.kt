package app.vivy.android

import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select

/** One connection, one draft. The receiver needs a live release before it can commit.
 * The sender's cutoff is issuing release, even if the final acknowledgment gets lost. */
internal object PeerExchange {
    enum class Stage { STARTING, LISTENING, FOUND, COMPARE, WAITING, PREVIEW, RELEASED, SAVED, DUPLICATE, BLOCKED, CLOSED, UNKNOWN }
    suspend fun run(link:PeerLink,note:PeerDraft.Note?,
                    show:suspend(Stage,String)->Unit,confirm:suspend()->Boolean,
                    save:suspend(PeerDraft.Note)->String):Stage = coroutineScope {
        val first=async(Dispatchers.IO){link.read()}
        try {
            show(Stage.COMPARE,link.code)
            check(confirm())
            show(Stage.WAITING,"")
            if(note!=null) {
                check(first.await()=="ready/1")
                link.send(note.wire())
                check(link.read()=="accept/"+note.id())
                show(Stage.RELEASED,"")
                link.send("release/"+note.id())
                when(link.read()){
                    "saved/"+note.id() -> Stage.SAVED
                    "duplicate/"+note.id() -> Stage.DUPLICATE
                    "blocked/"+note.id() -> Stage.BLOCKED
                    else -> Stage.UNKNOWN
                }
            } else {
                link.send("ready/1")
                val draft=requireNotNull(PeerDraft.parse(first.await()))
                val release=async(Dispatchers.IO){link.read()}
                show(Stage.PREVIEW,draft.wire())
                val add=async { confirm() }
                select<Unit> {
                    release.onAwait { error("premature") }
                    add.onAwait { check(it) }
                }
                show(Stage.WAITING,"")
                link.send("accept/"+draft.id())
                check(release.await()=="release/"+draft.id())
                val result=save(draft)
                check(result in setOf("saved","duplicate","blocked"))
                runCatching { link.send(result+"/"+draft.id()) }
                when(result){
                    "saved" -> Stage.SAVED
                    "duplicate" -> Stage.DUPLICATE
                    else -> Stage.BLOCKED
                }
            }
        } finally { runCatching {link.close()} }
    }
}
