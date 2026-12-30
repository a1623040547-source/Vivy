"""Exercise production layout callbacks on a deterministic frame queue, with kotlinc on PATH."""
from pathlib import Path
import subprocess
import tempfile
import os

source = Path('android/app/ChatScreen.kt').read_text()
def section(start, end):
    i = source.index(start)
    return source[i:source.index(end, i)]

fixture = '''
class Frames {
    val frames = ArrayDeque<()->Unit>()
    var deadline:Runnable? = null
    fun postDelayed(r:Runnable, ms:Int) { check(ms==10000); deadline=r }
    fun removeCallbacks(r:Runnable) { if (deadline===r) deadline=null }
    fun postOnAnimation(f:()->Unit) { frames.add(f) }
    fun drain() { repeat(32) { if (frames.isEmpty()) return; frames.removeFirst()() }; error("spinning") }
}
class Visit { fun ready(owner:Probe) = Unit }
class Probe(val trial:Boolean=true) {
    val host=this
    val view=Frames()
    val visit:Visit?=null
    val expected=this
    val rendered=mutableSetOf<String>()
    var loaded=false
    var checked=false
    var stopped=false
    var active=true
    var privateDisplay=false
    var accepted=0
    var failure=""
    val events=mutableListOf<String>()
    fun current()=active
    fun length()=0
    fun getString(i:Int)=""
    fun visibleNow(id:String)=id in rendered
    fun stoppedInstallProbe(owner:Probe)=stopped && !privateDisplay
    fun mountStoppedCheck(owner:Probe):Boolean {
        if (!stopped || privateDisplay) return false
        privateDisplay=true
        return true
    }
    fun layoutEvent(owner:Probe,state:String,n:Int) { events.add(state) }
    fun startupEvent(code:String,state:String) = Unit
    fun failed(reason:String) { failure=reason; checked=true; view.removeCallbacks(startupTimeout) }
    fun health(t:Boolean,c:Boolean,reason:String) { check(reason.isEmpty()); accepted++ }
    fun begin() { view.postDelayed(startupTimeout,10000); ready(); view.drain() }
    fun placeAll() {
        listOf("requirement","run","workspace","new").forEach { placed(it) }
        check(view.frames.size==1)
        view.drain()
        check(accepted==1 && failure.isEmpty() && view.deadline==null)
    }
''' + section('    private var awaitingPlacement', '    // An explicit widget tap') + section(
    '    fun ready() {','    fun failed(reason:String)') + '''
}
class Remount(val anchor:String?, val openingWidget:Int?, val prefetched:Boolean) {
    val host=this
    val sessions=this
    val messages=this
    val thread="sample"
    val trial=false
    var page=0
    var tail=0..0
    var fills=0
    fun count()=500
    fun length()=60
    fun reading(t:String)=if(anchor!=null) this else null
    fun key()=anchor
    fun takeTurns()=if(prefetched) mapOf(500 to "recent") else null
    fun bindActivity(seq:Int,row:String){ check(seq==500); fills++ }
    fun loadPublic(first:Int,last:Int,initial:Boolean,restoreRuns:Boolean) {
        tail=first..last
        if(restoreRuns) fills++
    }
    fun focusWidget(target:Int){page=target}
    fun loadPage(target:Int,initial:Boolean){page=target}
''' + section('    fun start() {','        if (visit != null) {') + '''
    }
}
fun main() {
    for (cached in listOf(true,false)) {
        for ((key,widget,expected) in listOf(Triple("10/0",null,10),Triple("10/0",120,120),Triple("490/0",null,0))) {
            val session=Remount(key,widget,cached)
            session.start()
            check(session.tail==(441..500) && session.fills==1 && session.page==expected)
        }
    }
    println("PASS live tail restored once alongside old reading position and widget target")
    for (trial in listOf(false,true)) {
        val late=Probe(trial)
        late.begin()
        check(late.events==listOf("waiting") && !late.checked && late.view.deadline!=null)
        late.placeAll()
        val empty=Probe(trial)
        empty.begin()
        empty.view.deadline!!.run()
        check(empty.failure=="Startup timed out")
        empty.placed("run")
        check(empty.accepted==0 && empty.view.frames.isEmpty())
        val partial=Probe(trial)
        partial.placed("run")
        partial.begin()
        check(partial.failure=="Missing Compose control requirement")
        val stale=Probe(trial)
        stale.begin()
        stale.active=false
        stale.placed("run")
        stale.view.deadline!!.run()
        check(!stale.checked && stale.view.frames.isEmpty())
    }
    val boundary=Probe()
    boundary.begin()
    listOf("requirement","run","workspace","new").forEach { boundary.placed(it) }
    boundary.view.deadline!!.run()
    boundary.view.drain()
    check(boundary.accepted==1 && boundary.failure.isEmpty())
    val incomplete=Probe()
    incomplete.begin()
    incomplete.placed("run")
    incomplete.view.deadline!!.run()
    incomplete.view.drain()
    check(incomplete.failure=="Missing Compose control requirement" && incomplete.accepted==0)
    val stopped=Probe()
    stopped.stopped=true
    stopped.begin()
    check(stopped.view.deadline==null && !stopped.checked)
    stopped.stopped=false
    repeat(2) { stopped.resumeInstallLayout() }
    stopped.placeAll()
    val live=Probe(false)
    live.stopped=true
    live.begin()
    check(live.privateDisplay && live.events==listOf("start","waiting"))
    live.placeAll()
    println("PASS deadline before frame, late placement, empty timeout, missing control, stale owner, stopped install, private remount")
}
'''
with tempfile.TemporaryDirectory() as d:
    Path(d, 'Check.kt').write_text(fixture)
    subprocess.run((['bash',os.environ['KOTLINC']] if 'KOTLINC' in os.environ else ['kotlinc'])+['-nowarn','Check.kt','-include-runtime','-d','check.jar'],cwd=d,check=True)
    subprocess.run(['java','-jar','check.jar'],cwd=d,check=True)
