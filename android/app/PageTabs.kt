package app.vivy.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Small sibling sets. The page supplies a bounded viewport, each pane owns its reading position. */
@Composable internal fun PageTabs(labels:List<String>, pane:@Composable ColumnScope.(Int)->Unit) {
    PageTabs(labels,true,null,true,pane)
}

@Composable internal fun PageTabs(labels:List<String>, enabled:Boolean=true, onChange:((Int)->Unit)?=null, scrollContent:Boolean=true, pane:@Composable ColumnScope.(Int)->Unit) {
    val pager=rememberPagerState { labels.size }
    val scope=rememberCoroutineScope()
    LaunchedEffect(pager.currentPage){onChange?.invoke(pager.currentPage)}
    // Precompose a pane when the gesture reaches it. Keep visited forms and scroll state alive.
    val visited=remember(labels.size){ mutableStateListOf(pager.currentPage) }
    LaunchedEffect(pager.targetPage) {
        if(pager.targetPage !in visited) visited.add(pager.targetPage)
    }
    val ink=MaterialTheme.colorScheme.onSurface
    val muted=MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=PageGutter).selectableGroup().height(IntrinsicSize.Min)) {
            labels.forEachIndexed { index,label ->
                val active=pager.currentPage==index
                Box(Modifier.weight(1f).fillMaxHeight().heightIn(min=48.dp).selectable(active,enabled=enabled,role=Role.Tab) {
                    scope.launch { pager.animateScrollToPage(index) }
                }.padding(horizontal=4.dp,vertical=10.dp),contentAlignment=Alignment.Center) {
                    Text(label,color=if(active) ink else muted,fontSize=15.sp,lineHeight=20.sp,
                        fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().padding(horizontal=PageGutter).height(3.dp)) {
            val step=size.width/labels.size
            val x=(pager.currentPage+pager.currentPageOffsetFraction+.5f)*step
            val mid=if(layoutDirection==LayoutDirection.Rtl)size.width-x else x
            val half=step*.31f
            drawLine(ink.copy(alpha=.10f),Offset(0f,center.y),Offset(size.width,center.y),1.dp.toPx())
            drawLine(ink,Offset(mid-half,center.y),Offset(mid+half,center.y),2.5.dp.toPx(),StrokeCap.Round)
        }
        HorizontalPager(state=pager,userScrollEnabled=enabled,modifier=Modifier.weight(1f).fillMaxWidth(),
            verticalAlignment=Alignment.Top,beyondViewportPageCount=labels.size-1) { index ->
            if(index in visited || index==pager.currentPage || index==pager.targetPage) Column(Modifier.fillMaxSize().then(if(scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal=PageGutter,vertical=16.dp),
                verticalArrangement=Arrangement.spacedBy(16.dp)) { pane(index) }
        }
    }
}
