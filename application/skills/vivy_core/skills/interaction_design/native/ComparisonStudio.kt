package app.vivy.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

// Both prints use the same geometry so the reveal isolates the colour decision.
private fun printStudy(night:Boolean):Bitmap {
    val bitmap=Bitmap.createBitmap(920,800,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(bitmap)
    val pen=Paint(Paint.ANTI_ALIAS_FLAG)
    fun tone(day:Int,dark:Int){pen.color=(if(night)dark else day) or 0xff000000.toInt()}
    tone(0xf7edd6,0x172739)
    canvas.drawColor(pen.color)
    tone(0x262e34,0xfff3d5)
    pen.textSize=31f
    pen.letterSpacing=.16f
    canvas.drawText("FIELD   /   07",52f,73f,pen)
    pen.textAlign=Paint.Align.RIGHT
    canvas.drawText(if(night)"DUSK" else "DAWN",868f,73f,pen)
    pen.textAlign=Paint.Align.LEFT
    pen.letterSpacing=-.04f
    pen.typeface=Typeface.SERIF
    pen.textSize=138f
    canvas.drawText("Stillwater",46f,234f,pen)
    tone(0xe96038,0xffdc9e)
    canvas.drawCircle(650f,451f,132f,pen)
    fun ridge(start:Float,vararg curve:Float) {
        val path=Path()
        path.moveTo(0f,start)
        for(i in curve.indices step 6)path.cubicTo(curve[i],curve[i+1],curve[i+2],curve[i+3],curve[i+4],curve[i+5])
        path.lineTo(920f,800f)
        path.lineTo(0f,800f)
        path.close()
        canvas.drawPath(path,pen)
    }
    tone(0x9bada1,0x536885)
    ridge(364f,227f,336f,362f,627f,920f,532f)
    tone(0x537871,0x304459)
    ridge(575f,270f,646f,741f,442f,920f,422f)
    tone(0x233e41,0x0c1726)
    ridge(446f,180f,463f,194f,631f,690f,647f,790f,653f,843f,656f,920f,655f)
    tone(0xd6daba,0x91a9b5)
    ridge(684f,310f,648f,708f,712f,920f,554f)
    tone(0x233e41,0x0c1726)
    ridge(800f,441f,764f,675f,706f,920f,704f)
    return bitmap
}

@Composable internal fun ComparisonStudio(host:Main,zh:Boolean) {
    fun t(en:String,cn:String)=if(zh)cn else en
    val scope=rememberCoroutineScope()
    var samples by remember { mutableStateOf<Pair<Bitmap,Bitmap>?>(null) }
    var photos by remember { mutableStateOf<Pair<Bitmap,Bitmap>?>(null) }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        samples=withContext(Dispatchers.Default){ printStudy(false) to printStudy(true) }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(2)) { uris ->
        if(uris.isNotEmpty()) {
            error=if(uris.distinct().size!=2 || uris.size!=2)t("Choose two different photos.","请选择两张不同的照片。") else ""
            if(error.isEmpty())scope.launch {
                loading=true
                try {
                    photos=withContext(Dispatchers.IO) {
                        val files=AttachmentFiles(host)
                        files.decodeSelection(uris[0],1280) to files.decodeSelection(uris[1],1280)
                    }
                } catch(cancel:CancellationException){ throw cancel }
                  catch(_:Exception){error=t("One photo couldn’t open. Try another.","照片无法打开，请更换后重试。")}
                finally { loading=false }
            }
        }
    }
    val pair=photos ?: samples
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Text(if(photos==null)t("Dawn and dusk","晨曦与暮色") else t("Compare your photos","对照照片"),
            style=MaterialTheme.typography.headlineSmall)
        if(pair!=null)key(pair){CompareImages(pair.first,pair.second,true,t("Drag the divider to compare.","拖动分界线对照两张图。"))}
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotEmpty()) Text(error,Modifier.semantics { liveRegion=LiveRegionMode.Polite },
            color=MaterialTheme.colorScheme.error)
        OutlinedButton(onClick={
            picker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },enabled=!loading,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){
            Text(if(loading)t("Opening photos…","正在打开照片…") else t("Choose two photos","选择两张照片"))
        }
        if(photos!=null)TextButton(onClick={photos=null;error=""},enabled=!loading){Text(t("Show sample","回到原图"))}
        SkillNote(if(photos==null)t("In a supported chat, the same view lets you choose between two images.",
            "在支持图片对照的对话里，你可以告诉助手更喜欢哪一张。")
            else t("This preview stays on your device.","本地预览，不会发送到对话。"))
    }
}
