package app.vivy.android

import org.json.JSONObject

fun main() {
    val long="Review the entire project.\n".repeat(45)
    val short="Review project scope and list open decisions."
    val task=JSONObject().put("thread","a").put("taskId","job").put("targetId","proj").put("requirement",long)
    val target=JSONObject().put("path","/local/p").put("id","proj").put("revision","r1")
    fun JSONObject.change(key:String,value:Any)=JSONObject(toString()).put(key,value)
    fun prepare(t:JSONObject=task,p:JSONObject=target,visible:String=long)=
        PeerSummary.prepare(short,"a",t,2,p,3,4L,visible)
    val summary=JSONObject().put("summary",short)
    check(PeerSummary.summary(summary)==short)
    check(PeerSummary.summary(summary.change("target","other"))==null)
    for(x in listOf("",false,1,JSONObject.NULL,long,"x".repeat(401),"line\nbreak","x\u202E!"))
        check(PeerSummary.summary(summary.change("summary",x))==null)
    check(PeerSummary.summary(summary.change("summary","x".repeat(398)+"😀"))!=null)
    check(prepare(visible="")==null && prepare(visible="prior")==null)
    val draft=checkNotNull(prepare())
    check(draft.text==short && PeerDraft.create(draft.text).wire().substringAfter('\n')==short)
    fun matches(t:JSONObject=task,p:JSONObject=target,chat:String="a",turn:Int=2,space:Int=3,epoch:Long=4L)=
        draft.matches(chat,t,turn,p,space,epoch)
    check(matches())
    check(!matches(chat="b") && !matches(turn=1) && !matches(space=5) && !matches(epoch=5L))
    for(key in listOf("thread","taskId","targetId","requirement"))
        check(!matches(t=task.change(key,"other")))
    for(key in listOf("id","path","revision")) check(!matches(p=target.change(key,"other")))
    for(key in listOf("manual","scheduledBy","roomOwner","roomTarget","roomForeground","reviewOnly","reviewOf")) {
        val changed=task.change(key,true)
        check(!matches(t=changed) && prepare(t=changed)==null)
    }
    check(!matches(t=task.change("userStopped",true)) && !matches(t=task.change("readOnly",true)))
    check(!matches(p=target.change("unavailable",true)) && prepare(p=target.change("revision",""))==null)
    println("PASS concise preview, wire isolation, latest turn, chat, task, project, revision, access and role guards")
}
