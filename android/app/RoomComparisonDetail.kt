package app.vivy.android

import android.graphics.Bitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import org.json.JSONObject

private data class ImagePair(val item:JSONObject,val left:Bitmap,val right:Bitmap)

@Composable
internal fun RoomComparisonDetail(host:Main,owner:String,id:String,revision:String,active:()->Boolean,
    onAnswer:((JSONObject)->Unit)?,onBack:()->Unit,recordedAnswer:String?) = key(owner,id,revision,recordedAnswer) {
    val scope=rememberCoroutineScope()
    val callback by rememberUpdatedState(onAnswer)
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    var selection by rememberSaveable { mutableIntStateOf(-1) }
    val result by produceState<Result<ImagePair>?>(null,attempt) {
        value=null
        value=withContext(Dispatchers.IO) {
            try {
                val item=checkNotNull(RoomComparisons.read(host,owner,id,revision))
                fun image(side:String)=checkNotNull(RoomComparisons.image(host,owner,item,side)).picture(host,1280)
                Result.success(ImagePair(item,image("a"),image("b")))
            } catch(e:CancellationException){throw e}
              catch(e:Exception){Result.failure(e)}
        }
    }
    BackHandler { if(!busy)onBack() }
    val colors=MaterialTheme.colorScheme
    val neutral=colors.onSurface.copy(alpha=.06f).compositeOver(colors.surface)
    Surface(Modifier.fillMaxSize(),color=colors.surface) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=18.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("A / B",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                IconButton(onClick=onBack,enabled=!busy,modifier=Modifier.semantics{contentDescription="Close comparison"}) {
                    Glyph("close",MaterialTheme.colorScheme.onSurface,Modifier.size(18.dp))
                }
            }
            val pair=result?.getOrNull()
            if(pair==null || invalid) {
                Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                    if(result==null) CircularProgressIndicator(Modifier.size(24.dp))
                    else {
                        Text("This comparison is unavailable. Nothing was sent.")
                        OutlinedButton({invalid=false;selection=-1;attempt++}){Text("Retry")}
                    }
                }
            } else {
                val source=pair.item.getJSONObject("source")
                val options=listOf(source.getJSONObject("a"),source.getJSONObject("b"))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text(source.getString("prompt"),style=MaterialTheme.typography.titleMedium)
                    val wide=pair.left.width>pair.left.height && pair.right.width>pair.right.height
                    CompareImages(pair.left,pair.right,slideFirst=wide)
                    if(recordedAnswer!=null) {
                        options.forEachIndexed { i,option ->
                            Text((if(i==0)"A   " else "B   ")+option.getString("label"))
                        }
                        Text(recordedAnswer,style=MaterialTheme.typography.titleMedium)
                    } else
                    Column(Modifier.selectableGroup()) {
                        (options.map{it.getString("label")}+"Neither").forEachIndexed { index,label ->
                            val chosen=selection==index
                            Row(Modifier.fillMaxWidth().heightIn(min=52.dp).clip(RoundedCornerShape(14.dp))
                                .background(if(chosen)neutral else Color.Transparent)
                                .selectable(chosen,enabled=!busy,role=Role.RadioButton,onClick={selection=index})
                                .padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                                if(index<2) Text(if(index==0)"A" else "B",Modifier.width(30.dp),style=MaterialTheme.typography.labelLarge)
                                Text(label,Modifier.weight(1f).padding(end=10.dp))
                                RadioButton(chosen,null,enabled=!busy,colors=RadioButtonDefaults.colors(selectedColor=colors.onSurface))
                            }
                        }
                    }
                }
                if(recordedAnswer==null && onAnswer!=null) Button(colors=ButtonDefaults.buttonColors(containerColor=colors.onSurface,contentColor=colors.surface),enabled=selection>=0 && !busy,modifier=Modifier.fillMaxWidth().padding(vertical=12.dp).heightIn(min=48.dp),
                    onClick={
                        if(busy || !active())return@Button
                        busy=true
                        val picked=options.getOrNull(selection)?.getString("id")
                        scope.launch {
                            val answer=withContext(Dispatchers.IO) {
                                try { RoomComparisons.answer(host,owner,pair.item,picked) }
                                catch(e:CancellationException){throw e}
                                catch(_:Exception){null}
                            }
                            if(answer!=null && active())callback?.invoke(answer)
                            else {busy=false;invalid=true}
                        }
                    }) { Text(if(busy)"Sending…" else "Send answer") }
            }
        }
    }
}

// A full-width portrait can exceed the height cap. aspectRatio would then
// measure past the cap and center the overflow over the title and controls.
private fun comparisonBounds(bounds:Constraints,ratio:Float,overlay:Boolean):Constraints {
    val aspect=(if(overlay)ratio else ratio*2).coerceIn(.75f,3.5f)
    val height=(bounds.maxWidth/aspect).roundToInt().coerceIn(bounds.minHeight,bounds.maxHeight)
    return bounds.copy(minHeight=height,maxHeight=height)
}

@Composable
internal fun CompareImages(left:Bitmap?,right:Bitmap?,slideFirst:Boolean=false,hint:String="") {
    var split by rememberSaveable { mutableFloatStateOf(.5f) }
    var width by remember { mutableIntStateOf(1) }
    var overlay by rememberSaveable { mutableStateOf(slideFirst) }
    val ratio=if(left==null || right==null)920f/800f else minOf(left.width.toFloat()/left.height,right.width.toFloat()/right.height)
    val frame=Modifier.fillMaxWidth().heightIn(max=420.dp).layout { measurable,bounds ->
        val child=measurable.measure(comparisonBounds(bounds,ratio,overlay))
        layout(child.width,child.height) { child.placeRelative(0,0) }
    }
    val shape=RoundedCornerShape(16.dp)
    val ground=MaterialTheme.colorScheme.onSurface.copy(alpha=.06f).compositeOver(MaterialTheme.colorScheme.surface)
    @Composable fun picture(bitmap:Bitmap,name:String,m:Modifier) =
        Image(bitmap.asImageBitmap(),name,m,contentScale=ContentScale.Fit)
    if(left==null || right==null) Surface(modifier=frame,shape=shape,color=ground) {}
    else if(!overlay) {
        Row(frame,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            val half=Modifier.weight(1f).fillMaxHeight().clip(shape).background(ground)
            picture(left,"A",half)
            picture(right,"B",half)
        }
    } else {
        Box(frame.clip(shape).background(ground).onSizeChanged{width=it.width.coerceAtLeast(1)}
            .semantics {
                contentDescription="Reveal image A over B"
                progressBarRangeInfo=ProgressBarRangeInfo(split,0f..1f)
                setProgress { split=it.coerceIn(0f,1f);true }
            }.draggable(rememberDraggableState{split=(split+it/width).coerceIn(0f,1f)},Orientation.Horizontal)) {
            picture(right,"B",Modifier.fillMaxSize())
            picture(left,"A",Modifier.fillMaxSize().drawWithContent {
                val x=size.width*split
                clipRect(right=x){drawRect(ground);this@drawWithContent.drawContent()}
                drawLine(Color.Black.copy(alpha=.5f),Offset(x,0f),Offset(x,size.height),4.dp.toPx())
                drawLine(Color.White,Offset(x,0f),Offset(x,size.height),2.dp.toPx())
                val point=Offset(x,size.height*.5f)
                drawCircle(Color.Black,15.dp.toPx(),point)
                for(d in listOf(-1,1)) for(v in listOf(-1,1))
                    drawLine(Color.White,point+Offset(d*7.dp.toPx(),0f),point+Offset(d*3.dp.toPx(),v*4.dp.toPx()),1.6.dp.toPx())
            })
        }
    }
    Row(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.Center) {
        listOf("Side by side","Slide").forEachIndexed{index,label->
            FilterChip(colors=FilterChipDefaults.filterChipColors(selectedContainerColor=MaterialTheme.colorScheme.onSurface,selectedLabelColor=MaterialTheme.colorScheme.surface),enabled=left!=null && right!=null,selected=overlay==(index==1),onClick={overlay=index==1},label={Text(label)},modifier=Modifier.padding(horizontal=4.dp))
        }
    }
    if(overlay && hint.isNotEmpty()) SkillNote(hint)
}
