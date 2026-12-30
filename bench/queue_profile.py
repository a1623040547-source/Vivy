"""Offline queue identity test. Run with python3 bench/queue_profile.py /path/to/org.json.jar.
Uses kotlinc or the Gradle cached compiler. No device, real credentials or model.
"""
from pathlib import Path
import re, shutil, subprocess, sys, tempfile

kernel = Path(__file__).resolve().parents[1] / "android/kernel"
schedules = (kernel/"Schedules.kt").read_text()
queue = (kernel/"TaskQueue.kt").read_text()
identity = schedules[schedules.index("    fun sealedDestination"):schedules.index("    fun blocked(")]
capture = re.search(r"host.sessions.effort\(\),(.+)\)", queue)[1]
guard = queue[queue.index("    fun matchesConnection"):queue.index("    fun start()")] if "fun matchesConnection" in queue else ""
condition = re.search(r"if\((.+)\) \{\n +notice\(.+Restore the original connection", queue)[1]
# Only the opaque storage and Android preferences are simulated. A new handle
# represents the same config after a fresh seal, as on a connection switch.
src = """
import org.json.*
import java.util.UUID
class Gateway {
    var selected="A"
    var revision="first"
    var pinned=""
    val settings=JSONObject().put("token","test").put("url","fixture").put("model","small")
    val context=this
    fun getSharedPreferences(name:String, mode:Int)=this
    fun getString(key:String, fallback:String)=selected
    fun config()=settings
    fun ready()=modelRevision().isNotEmpty()
    fun modelRevision()=pinned.ifEmpty { revision }
    fun defaultRevision()=revision
    fun profileKey()=profileKey(modelRevision())
    fun canSchedule()=false
    fun seal(o:JSONObject)=UUID.randomUUID().toString().also { store[it]=o }
    fun open(id:String)=store.getValue(id)
    companion object {
        val store=mutableMapOf<String,JSONObject>()
        fun hash(bytes:ByteArray)=UUID.nameUUIDFromBytes(bytes).toString()
        fun profileKey(rev:String)=hash(rev.toByteArray())
    }
}
object Schedules {
""" + identity + """
}
data class Entry(val profile:String,val after:String="prior")
class Queue(val gateway:Gateway){
    val host=this
    var editingQueue=false
    val task=JSONObject().put("taskId","prior")
    var started=false
    fun start(){ started=true }
    fun entries()=listOf(Entry("test"))
""" + re.search(r"    companion object \{.*?\n    \}", queue, re.S)[0] + "\n" + queue[queue.index("    fun ready()"):queue.index("    fun matchesConnection")] + """
    fun save()=Entry("""+capture+""")
""" + guard + """
    fun accepts(row:Entry)=!("""+condition+""")
}
fun main(){
    val original=Queue(Gateway())
    val row=original.save()
    val old=Entry(original.gateway.profileKey())
    val g=Gateway()
    val q=Queue(g)
    val allowed=setOf("Completed","Answered","Draft saved","Activated","Exported")
    for(status in allowed + listOf("Cancelled","Running","Interrupted","Declined","Failed","Review required","Paused","Installing","Closed","")) {
        q.started=false
        q.task.put("status",status)
        q.ready()
        check(q.started==(status in allowed)) { status }
    }
    q.task.put("status","Activated").put("updateCall","install")
    q.ready()
    check(!q.started)
    q.task.remove("updateCall")
    q.task.put("taskId","other")
    q.ready()
    check(!q.started)
    q.task.put("taskId","prior")
    q.editingQueue=true
    q.ready()
    check(!q.started)
    q.editingQueue=false
    q.ready()
    check(q.started)
    println("PASS auto-advance statuses, pending activation receipt, predecessor and edit release")
    check(q.accepts(row) && q.accepts(old))
    g.revision="second"
    g.selected="B"
    check(!q.accepts(row))
    g.selected="A"
    g.revision="resealed"
    check(!q.accepts(old))
    check(q.accepts(row)) { "Reselecting the original account stalled the queue" }
    for(k in listOf("token","pin","model","url","chatgpt")){
        val value=g.settings.opt(k)
        g.settings.put(k,if(k=="chatgpt") true else "other")
        check(!q.accepts(row)) { k }
        g.settings.put(k,value)
    }
    g.settings.put("displayName","renamed")
    check(q.accepts(row))
    check(!q.accepts(Entry("invalid")))
    g.pinned=g.revision
    g.revision="another"
    check(!q.accepts(row))
    g.pinned=""
    g.revision=""
    check(!q.accepts(row))
    println("PASS queue reselection, legacy revision, account, transport edits, rename, invalid marker, pinned switch and disconnect")
}
"""
jar = str(Path(sys.argv[1]).resolve())
with tempfile.TemporaryDirectory() as tmp:
    f = Path(tmp)/"QueueCheck.kt"
    f.write_text(src)
    if shutil.which("kotlinc"):
        subprocess.run(["kotlinc",str(f),"-classpath",jar,"-include-runtime","-d",tmp+"/q.jar"],check=True)
        cp = tmp+"/q.jar:"+jar
    else:
        cache = Path.home()/".gradle/caches/modules-2/files-2.1"
        cp = ":".join([tmp,jar]+[str(p) for name in ("org.jetbrains.kotlin/kotlin-compiler-embeddable",
            "org.jetbrains.kotlin/kotlin-stdlib","org.jetbrains.kotlin/kotlin-reflect",
            "org.jetbrains.kotlin/kotlin-script-runtime","org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm",
            "org.jetbrains/annotations") for p in (cache/name).rglob("*.jar")])
        subprocess.run(["java","-cp",cp,"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler","-no-stdlib",
            "-no-reflect","-classpath",cp,str(f),"-d",tmp],check=True)
    subprocess.run(["java","-cp",cp,"QueueCheckKt"],check=True)
