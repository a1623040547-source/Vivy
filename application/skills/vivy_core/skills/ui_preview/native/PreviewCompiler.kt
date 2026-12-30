package app.vivy.android

import android.content.Context
import android.os.SystemClock.elapsedRealtime
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import org.json.JSONObject

/** Inputs come from a single editable snapshot. Only cache artifacts from a completed stage. */
internal class PreviewCompiler(private val ctx:Context, private val dir:File) {
    private val job=File(dir,"work")
    private val engine=Engine(ctx,{_,_,_->},job)
    fun cancel()=engine.cancel()

    fun prepare(request:JSONObject):JSONObject {
        val start=elapsedRealtime()
        val installed=ctx.packageManager.getPackageInfo(ctx.packageName,0).longVersionCode
        val sources=request.getJSONObject("source")
        val component=request.getString("component")
        require(component.matches(Regex("[A-Za-z_]\\w*(\\.[A-Za-z_]\\w*)+")))
        job.deleteRecursively()
        check(job.mkdirs())
        val kit=engine.tools()
        val sdk="$kit/android/android.jar"
        val aapt=ComponentInputs.builder(ctx).bin.path+"/libaapt2.so"
        val res=File(job,"res").apply { mkdir() }
        val src=File(job,"src").apply { mkdir() }
        val generated=File(dir,"generated")
        val linked=File(dir,"resources.apk")
        val keys=sources.keys().asSequence().filter { it!=MavenGraph.PATH }.sorted().toList()
        val bytes=keys.associateWith { name ->
            require(Engine.sourcePath(name) || SkillAssembly.nativePath(name))
            val value=sources.getString(name)
            if(name.endsWith(".kt")||name.endsWith(".java")) {
                File(src,name).apply { parentFile!!.mkdirs(); writeText(value) }
            } else {
                require(name.startsWith("android/app/res/"))
                File(res,name.removePrefix("android/app/res/")).writeBytesWithFolder(
                    if(name.endsWith(".xml"))value.toByteArray() else Base64.getDecoder().decode(value.removePrefix("base64:")))
            }
            value
        }
        fun key(items:Map<String,String>, extra:String):String {
            val sum=MessageDigest.getInstance("SHA-256")
            for((path,body) in items)sum.update(("${path.length}:$path${body.length}:$body").toByteArray())
            return sum.digest((kit.name+extra).toByteArray()).joinToString(""){"%02x".format(it)}
        }
        val ns=request.getString("namespace")
        require(ns.matches(Regex("[a-zA-Z_]\\w*(\\.[A-Za-z_]\\w*)+")))
        val host=ns==AppIdentity.NAMESPACE
        val libraries=engine.libraries(sources,if(host) AppIdentity.VIVY else ns,host)
        // The resolved graph, including transitive artifacts, changes both generated
        // R classes and DEX even when the selected source text is byte-identical.
        val lock=engine.projectLock ?: sources.optString(MavenGraph.PATH)
        val dependencies=key(mapOf(MavenGraph.PATH to lock),ns)
        val resourceId=key(bytes.filterKeys { it.startsWith("android/app/res/") }, dependencies)
        val stamp=File(dir,"resource.key")
        val link=!(stamp.exists() && stamp.readText()==resourceId && linked.isFile && File(dir,"symbols").isFile && generated.isDirectory)
        val ready=elapsedRealtime()
        if(link) {
            stamp.delete()
            generated.deleteRecursively()
            generated.mkdirs()
            File(job,"AndroidManifest.xml").writeText("""<manifest package="$ns"><application/></manifest>""")
            val args=mutableListOf(aapt,"link","--manifest","AndroidManifest.xml","-I",sdk,
                "--package-id","0x80","--java",generated.path,"--output-text-symbols","symbols.txt","-o","resources.apk")
            if(libraries.packages.isNotEmpty()) {
                // Validate the restricted merger just like export. Never start or
                // register library components in the preview process.
                val root=MavenGraph.xml("""<manifest package="$ns"><application/></manifest>""")
                libraries.merge(root,MavenGraph.children(root,"application").single())
                args.addAll(listOf("--auto-add-overlay","--extra-packages",libraries.packages.joinToString(":"),"$kit/libs.zip"))
                for(folder in libraries.resources) {
                    val flat=File(folder.parentFile,"compiled.zip").path
                    engine.run(listOf(aapt,"compile","--dir",folder.path,"-o",flat))
                    args.addAll(listOf("-R",flat))
                }
            }
            if(res.listFiles()!!.isNotEmpty()){
                engine.run(listOf(aapt,"compile","--dir","res","-o","flat.zip"))
                if(libraries.packages.isNotEmpty())args.add("-R")
                args.add("flat.zip")
            }
            engine.run(args)
            File(job,"resources.apk").copyTo(linked,true)
            File(job,"symbols.txt").copyTo(File(dir,"symbols"),true)
            stamp.writeText(resourceId)
        }
        val linkedAt=elapsedRealtime()
        val input=if(request.optBoolean("takes_data")) "org.json.JSONObject(payload).apply { fixture?.let { put(\"_fixture\",it) } }" else ""
        val binding="""private var fixture:java.util.function.Function<String,org.json.JSONObject>?=null
 fun bind(value:java.util.function.Function<String,org.json.JSONObject>) { fixture=value }"""
        val wrapper=if(request.has("function")) """package app.vivy.preview
class Entry { $binding
 fun runCase(payload:String): Boolean = $component($input) }
""" else """package app.vivy.preview
import androidx.compose.ui.platform.ComposeView
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
class Entry { $binding
 fun show(view:ComposeView,payload:String,ink:Int,scheme:ColorScheme?) {
  view.setContent { MaterialTheme(colorScheme=scheme ?: MaterialTheme.colorScheme) { CompositionLocalProvider(LocalContentColor provides Color(ink)) { Column(Modifier.fillMaxWidth()) { $component($input) } } } }
 }
}"""
        File(src,"Entry.kt").writeText(wrapper)
        val codeId=key(bytes.filterKeys { !it.startsWith("android/app/res/") },
            dependencies+installed+File(dir,"symbols").readText()+wrapper)
        val last=File(dir,"code.key")
        val dex=File(dir,"preview.dex")
        val compile=!(dex.isFile && last.exists() && last.readText()==codeId)
        if(compile) {
            last.delete()
            val classpath=(listOf(sdk,Engine.jars(File(kit,"api")))+libraries.jars).joinToString(":")
            val output=engine.compile(src,generated,classpath,sdk,libraries.jars)
            require(!File(output,"classes2.dex").exists()){"Reduce the preview dependency slice"}
            dex.delete()
            dex.outputStream().use { sink ->
                check(dex.setReadOnly())
                File(output,"classes.dex").inputStream().use { it.copyTo(sink) }
            }
            last.writeText(codeId)
        }
        job.deleteRecursively()
        return JSONObject().put("code",codeId).put("resources",resourceId)
            .put("dependencyScope",if(request.optBoolean("folderOnly")) "folder_only" else "project")
            .put("dependencies",dependencies).put("libraryJars",libraries.jars.size)
            .put("prepare_ms",ready-start).put("link_ms",linkedAt-ready)
            .put("compile_ms",elapsedRealtime()-linkedAt).put("compiled",compile).put("linked",link)
            .put("dex_bytes",dex.length()).put("resource_bytes",linked.length())
    }
    private fun File.writeBytesWithFolder(data:ByteArray) { parentFile!!.mkdirs();writeBytes(data) }
}
