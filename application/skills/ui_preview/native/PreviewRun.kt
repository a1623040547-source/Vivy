package app.vivy.android

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.SystemClock.elapsedRealtime
import org.json.*
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

internal class PreviewRun {
    private val requestCode=29401
    private var completion:((Int)->Unit)?=null
    var image:android.graphics.Bitmap?=null
    fun returned(host:Main,code:Int,result:Int):Boolean{
        if(code!=requestCode)return false
        val end=completion
        completion=null
        end?.invoke(result)
        return true
    }
    fun start(guide:SkillGuide,q:JSONObject,current:()->Boolean,done:(JSONObject)->Unit){
        val host=guide.host
        if(completion!=null){done(SkillSpace.failure("busy"));return}
        if(android.os.Build.VERSION.SDK_INT<30){done(SkillSpace.failure("unsupported"));return}
        val start=elapsedRealtime()
        val owner=host.thread
        val style=DialogStyle.current(host)
        val token=UUID.randomUUID().toString()
        val root=File(host.cacheDir,"ui-preview")
        val dir=File(root,token)
        image=null
        fun fail(t:Exception){
            host.runOnUiThread { completion=null;if(current())done(SkillSpace.failure("invalid").put("data",JSONObject().put("diagnostic",t.toString().take(800)).put("stale",true))) }
        }
        completion={}
        host.workspace.execute {
            try{
                val target=host.skills.target()
                val path=WorkspacePath.resolve(target.getString("path"))
                require(path.root.isEmpty()){"Open the project root to include android/app/res"}
                val snapshot=host.skills.workspace.workingSource()
                val selected=JSONObject()
                val paths=q.getJSONArray("files")
                for(key in listOf("width","height","font"))
                    require(!q.has(key) || q.getString(key).toDoubleOrNull()?.isFinite()==true){"Invalid $key"}
                require(paths.length()>0)
                for(i in 0 until paths.length()){
                    val item=paths.getString(i)
                    require(item.endsWith(".kt")||item.endsWith(".java"))
                    selected.put(path.root+item,snapshot.getString(item))
                }
                for(item in snapshot.keys())if((path.root+item).startsWith("android/app/res/"))selected.put(path.root+item,snapshot.getString(item))
                val input=JSONObject(q.toString()).put("ink",if(path.host())style.ink else android.graphics.Color.BLACK).put("namespace",if(path.host())AppIdentity.NAMESPACE else path.project)
                    .put("takes_data",q.has("data")).put("source",selected)
                input.remove("hostPalette")
                if(path.host()) input.put("hostPalette",JSONObject().put("surface",style.surface).put("accent",style.accent))
                root.listFiles()?.filter { it.name.length==36 }?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach { it.deleteRecursively() }
                check(dir.mkdirs())
                File(dir,"input").writeText(input.toString())
                host.runOnUiThread {
                    if(!current() || host.thread!=owner){completion=null;return@runOnUiThread}
                    completion={ result->
                        host.workspace.execute {
                            try {
                                val answer=if(result==Activity.RESULT_OK) JSONObject(File(dir,"result").readText())
                                    else SkillSpace.failure("cancelled")
                                File(dir,"input").delete()
                                val png=File(dir,"frame.png")
                                if(answer.optBoolean("ok")){
                                    check(owner==host.thread && path.path==host.skills.target().getString("path"))
                                    val now=host.skills.workspace.workingSource()
                                    check(now.keys().asSequence().none { it.startsWith("android/app/res/") && !selected.has(it) }){"Resources changed"}
                                    for(name in selected.keys())check(now.optString(name.removePrefix(path.root))==selected.getString(name)){"Stale preview"}
                                    image=checkNotNull(BitmapFactory.decodeFile(png.path))
                                    answer.getJSONObject("data").put("file",png.path).put("total_ms",elapsedRealtime()-start)
                                }
                                host.runOnUiThread receipt@{
                                    if (!current()) return@receipt
                                    // Only the latest observed render belongs to the turn. Never log full paths or pixels.
                                    if (answer.optBoolean("ok") && q.optString("observe")=="true") {
                                        guide.presentRender(token)
                                    }
                                    done(answer)
                                }
                            }catch(t:Exception){fail(t)}
                        }
                    }
                    try {host.startActivityForResult(Intent(host,PreviewActivity::class.java).putExtra("request",token),requestCode)}
                    catch(t:Exception){fail(t)}
                }
            }catch(t:Exception){fail(t)}
        }
    }
}
