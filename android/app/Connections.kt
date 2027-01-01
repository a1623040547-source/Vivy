package app.vivy.android

import org.json.JSONObject
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.net.MalformedURLException

internal class Connections(private val host: Main) {
    private val zh get() = host.resources.configuration.locales[0].language == "zh"

    private var picked: ((Uri) -> Unit)? = null
    private val unavailable get() = host.getString(R.string.vi_connection_folder_access)

    // Navigation may cancel the surface. Complete the committed host change on main.
    private suspend fun <T> commit(stopRequests:Boolean=false, change:()->T):T =
        withContext(NonCancellable) {
            val result=withContext(Dispatchers.IO) { change() }
            if (stopRequests) host.requests.disconnect()
            if (stopRequests || !host.running) host.authorized=false
            runCatching { Schedules.restore(host) }
            result
        }

    fun returned(code: Int, result: Int, intent: Intent?): Boolean {
        if (code != 29471) return false
        val callback = picked
        picked = null
        if (result == android.app.Activity.RESULT_OK) intent?.data?.let { callback?.invoke(it) }
        return true
    }

    @Composable private fun Action(label:String, icon:String, hint:String="", enabled:Boolean=true,
                                   destructive:Boolean=false, singleHint:Boolean=false, run:()->Unit) {
        val colors=MaterialTheme.colorScheme
        val ink=if(destructive) colors.error else colors.onSurface
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(enabled=enabled,role=Role.Button,onClick=run).heightIn(min=50.dp)
            .padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)){
            if(icon.isNotEmpty()) Glyph(icon,ink,Modifier.size(20.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(label,color=if(enabled) ink else colors.onSurfaceVariant,fontSize=16.sp,
                    fontWeight=FontWeight.Medium,lineHeight=21.sp)
                if(hint.isNotEmpty()) Text(hint,color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=19.sp,
                    maxLines=if(singleHint)1 else Int.MAX_VALUE,overflow=if(singleHint)TextOverflow.MiddleEllipsis else TextOverflow.Clip)
            }
            if(!destructive) Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).rotate(-90f))
        }
    }

    @Composable private fun Folder(page: AppPage, next: Runnable?, available:Boolean=true) {
        val enabled = host.gateway.folderEnabled()
        val title = host.getString(R.string.vi_connection_storage)
        Destination(title,"folder",if(enabled)host.getString(R.string.vi_connection_encrypted_folder) else host.getString(R.string.vi_connection_device_only),available) {
            picked = { uri -> if (page.isShowing) unlock(uri, page, next, title) }
            try {
                host.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 29471)
            } catch (_: Exception) { picked = null; host.message(unavailable) }
        }
    }

    private fun unlock(uri: Uri, origin: AppPage, next: Runnable?, title: String) {
        host.pages.open(title, privateInput = true) { page ->
            var selection by remember { mutableStateOf<ConnectionFolder.Selection?>(null) }
            var recoverable by remember { mutableStateOf(false) }
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            var confirm by remember { mutableStateOf("") }
            val scope = rememberCoroutineScope()
            LaunchedEffect(uri) {
                try { selection = withContext(Dispatchers.IO) { ConnectionFolder.inspect(host.gateway, uri) } }
                catch (_: Exception) { error = unavailable }
            }
            val target = selection
            val mode = target?.mode
            val create = mode == ConnectionFolder.Protection.NEW
            val unlock = mode == ConnectionFolder.Protection.PASSPHRASE
            if (mode == ConnectionFolder.Protection.LOCKED) {
                Text(host.getString(R.string.vi_connection_folder_locked))
            } else if (target != null) {
                Text(if(unlock)host.getString(R.string.vi_connection_unlock_title) else host.getString(R.string.vi_connection_encrypted_folder),
                    fontSize=22.sp,fontWeight=FontWeight.SemiBold)
                if (target.replacing) Text(host.getString(R.string.vi_connection_cancel_switch))
                Text(if (target.migrating) host.getString(R.string.vi_connection_copy_keys)
                    else if (create) host.getString(R.string.vi_connection_save_keys)
                    else if(!host.gateway.folderEnabled() && host.gateway.defaultRevision().isNotEmpty())
                        host.getString(R.string.vi_connection_merge_keys)
                    else host.getString(R.string.vi_connection_use_saved))
                if (!unlock) {
                    Row(Modifier.fillMaxWidth().toggleable(recoverable, enabled = !busy, role = Role.Switch) {
                        recoverable = it
                        password = ""; confirm = ""; error = ""
                    }.padding(vertical=12.dp), verticalAlignment=Alignment.CenterVertically) {
                        Text(host.getString(R.string.vi_connection_recover), Modifier.weight(1f), fontWeight=FontWeight.Medium)
                        Switch(checked=recoverable, onCheckedChange=null, enabled=!busy)
                    }
                    Text(if (recoverable) host.getString(R.string.vi_connection_key_help)
                        else host.getString(R.string.vi_connection_device_help),
                        color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
                }
                if (unlock || recoverable) {
                    val first = remember { FocusRequester() }
                    val second = remember { FocusRequester() }
                    Field(host.getString(R.string.vi_connection_passphrase), password, first, KeyboardType.Password, null,
                        if (recoverable) second else null) { password = it; error = "" }
                    if (recoverable) Field(host.getString(R.string.vi_connection_repeat_passphrase), confirm, second, KeyboardType.Password,
                        null, null) { confirm = it; error = "" }
                }
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top=16.dp), onClick = {
                    if ((unlock || recoverable) && (password.isBlank() || (recoverable && (password.length < 12 || password != confirm)))) {
                        error = if(unlock)host.getString(R.string.vi_connection_missing_passphrase) else host.getString(R.string.vi_connection_mismatch)
                        return@Button
                    }
                    val secret = if (unlock || recoverable) password.toCharArray() else null
                    busy = true
                    error = ""
                    scope.launch {
                        try {
                            val ready = commit(stopRequests=true) { ConnectionFolder.bind(host.gateway, uri, secret, target) }
                            if (page.isShowing) {
                                password = ""; confirm = ""
                                origin.dismiss()
                                if (ready && next != null) next.run() else show(next)
                            }
                        } catch (_: Exception) {
                            error = if (!unlock) unavailable else host.getString(R.string.vi_connection_unlock_failed)
                        } finally { secret?.fill('\u0000'); busy = false }
                    }
                }) { Text(if (busy) host.getString(R.string.vi_connection_working) else if (target.migrating) host.getString(R.string.vi_connection_copy_switch) else if (!unlock) host.getString(R.string.vi_connection_use_folder) else host.getString(R.string.vi_connection_unlock)) }
            } else if (error.isEmpty()) LinearProgressIndicator()
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }

    @Composable private fun EffortFallback(model:String, saved:List<String>, enabled:Boolean, save:(Array<String>)->Unit) {
        val colors=MaterialTheme.colorScheme
        var expanded by remember { mutableStateOf(false) }
        var selected by remember(saved) { mutableStateOf(saved.toSet()) }
        val summary=if(saved.isEmpty())host.getString(R.string.vi_connection_catalogue)
            else saved.joinToString(" · "){effortLabel(it,zh)}
        Column {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable(enabled=enabled,role=Role.Button){
                    selected=saved.toSet()
                    expanded=!expanded
                }.heightIn(min=50.dp).padding(vertical=6.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Glyph("adjust",colors.onSurface,Modifier.size(20.dp))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text(host.getString(R.string.vi_connection_effort),fontSize=16.sp,fontWeight=FontWeight.Medium,lineHeight=21.sp)
                    Text(summary,color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=19.sp)
                }
                Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).disclosureRotation(expanded))
            }
            CollapseBody(expanded){
                Column(Modifier.fillMaxWidth()){
                    Text(host.getString(R.string.vi_connection_effort_help, model),
                        style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                    for(code in ChatWire.MANUAL_EFFORTS){
                        val on=code in selected
                        Row(Modifier.fillMaxWidth().toggleable(value=on,enabled=enabled,role=Role.Checkbox){
                            selected=if(it)selected+code else selected-code
                        }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(if(zh)effortLabel(code,true)+" · "+code else code,Modifier.weight(1f))
                            Checkbox(on,null,enabled=enabled)
                        }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                        TextButton({expanded=false},enabled=enabled){Text(host.getString(R.string.vi_connection_cancel))}
                        TextButton({save(selected.toTypedArray())},enabled=enabled&&selected!=saved.toSet()){
                            Text(if(selected.isEmpty())host.getString(R.string.vi_connection_use_catalogue) else host.getString(R.string.vi_connection_save))
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Destination(title:String, icon:String, status:String, enabled:Boolean, open:(()->Unit)?=null) {
        val colors=MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .then(if(open==null)Modifier else Modifier.clickable(enabled=enabled,role=Role.Button,onClick=open)).heightIn(min=56.dp).padding(vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Glyph(icon,colors.onSurface,Modifier.size(20.dp))
            Text(title,Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.Medium)
            Text(status,color=colors.onSurfaceVariant,fontSize=15.sp)
            if(open!=null)Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).rotate(-90f))
        }
    }

    @Composable private fun RefreshModels(expected:String) {
        val state by ResearchEvaluation.state.collectAsState()
        val label=host.getString(R.string.vi_connection_refresh)
        val loading=state.stage==ResearchEvaluation.Stage.DISCOVERY
        val ink=MaterialTheme.colorScheme.onSurface
        IconButton(enabled=!state.busy && expected==host.gateway.defaultRevision(),
            onClick={ ResearchEvaluation.start(host,expected) },
            modifier=Modifier.size(48.dp).semantics { contentDescription=label }) {
            if(loading) CircularProgressIndicator(Modifier.size(19.dp),color=ink,strokeWidth=2.dp)
            else Canvas(Modifier.size(18.dp)){
                val w=size.width
                val stroke=2.dp.toPx()
                drawArc(ink,12f,298f,false,style=Stroke(stroke))
                val tip=Offset(w*.84f,w*.13f)
                drawLine(ink,tip,tip+Offset(-w*.31f,0f),stroke)
                drawLine(ink,tip,tip+Offset(0f,-w*.16f),stroke)
            }
        }
    }

    @Composable private fun Routing(expected:String,enabled:Boolean,model:String,visible:Boolean,depth:Int=0) {
        val profile=remember(expected){Gateway.profileKey(expected)}
        val live by ResearchEvaluation.state.collectAsState()
        val job=live.takeIf { it.profile==profile } ?: ResearchEvaluation.State(profile)
        LaunchedEffect(profile,live.busy){ResearchEvaluation.restore(host.applicationContext,expected)}
        var selected by remember { mutableStateOf("") }
        var resume by remember { mutableStateOf(false) }
        var confirm by remember { mutableStateOf(false) }
        val muted=MaterialTheme.colorScheme.onSurfaceVariant
        fun now()=android.os.SystemClock.elapsedRealtime()
        // The preference survives restart. A grant to use a particular model never does.
        var opted by remember(profile){mutableStateOf(ResearchEvaluation.opted(host,profile))}
        var active by remember(profile){mutableStateOf(ResearchRoute.enabled(profile,now()))}
        LaunchedEffect(visible,job,depth){
            opted=ResearchEvaluation.opted(host,profile)
            active=ResearchRoute.enabled(profile,now())
        }
        fun setPolicy(on:Boolean) {
            if(expected!=host.gateway.defaultRevision())return
            if(!on){
                active=null
                confirm=false
            }
            opted=on
            ResearchEvaluation.policy(host,profile,on)
        }
        val proof=job.proof
        var ready by remember(proof,job.catalog){mutableStateOf(proof?.available(job.catalog,profile,now())==true)}
        LaunchedEffect(active,proof,job.catalog){
            if(!ready)confirm=false
            while(active!=null || ready){
                delay(1000)
                active=ResearchRoute.enabled(profile,now())
                ready=proof?.available(job.catalog,profile,now())==true
                if(!ready)confirm=false
            }
        }
        val free=enabled && !live.busy
        val total=ResearchTrial.TASKS*2
        val canResume=job.candidate.isNotEmpty() && proof==null && !job.busy
        val title=host.getString(R.string.vi_connection_routing)
        val status=host.getString(if(opted)R.string.vi_connection_on else R.string.vi_connection_off)
        fun open(next:Int,heading:String) {
            host.pages.open(heading,scroll=next!=2,privateInput=true,
                action=if(next==2) { _ -> RefreshModels(expected) } else null){page -> Routing(expected,true,model,page.active,next)}
        }
        if(depth==0){
            Destination(title,"adjust",status,enabled){open(1,title)}
            return
        }
        // Only the displayed rows survive discovery. Never use a cached row for a grant.
        var displayed by remember(profile){mutableStateOf<ResearchRoute.Catalog?>(null)}
        SideEffect { job.catalog?.let { displayed=it } }
        val discovery=job.stage==ResearchEvaluation.Stage.DISCOVERY
        val failed=job.stage==ResearchEvaluation.Stage.FAILED
        val listData=job.catalog ?: displayed.takeIf { discovery || failed || job.stage==ResearchEvaluation.Stage.STOPPED }
        val catalog=listData ?: proof?.catalog()
        fun providerName(raw:String)=when {
            raw.startsWith("ChatGPT ·") -> "ChatGPT"
            raw.matches(Regex("[0-9a-f]{8}")) -> host.getString(R.string.vi_connection_api_key)
            else -> raw.replace(Regex(""" · [a-f0-9]{8}$"""),"")
        }
        fun label(id:String):String {
            val list=catalog ?: return host.getString(R.string.vi_connection_comparison)
            val target=list.targets()[id] ?: return host.getString(R.string.vi_connection_comparison)
            val same=listOf(list.current())+list.candidates()
            val matches=same.mapNotNull { list.targets()[it] }.filter { it.model()==target.model() }
            if(matches.size==1)return target.model()
            val number=matches.indexOf(target)+1
            val name=providerName(target.label().removeSuffix(" · "+target.model()))
            return target.model()+" · "+name+" "+number
        }
        val progress=when {
            job.stage==ResearchEvaluation.Stage.DISCOVERY -> host.getString(R.string.vi_connection_route_loading)
            job.busy -> host.getString(R.string.vi_connection_route_testing)+" · "+job.completed+" / "+total
            job.stage==ResearchEvaluation.Stage.FAILED -> host.getString(R.string.vi_connection_route_failed)
            canResume && job.completed>=total -> host.getString(R.string.vi_connection_recheck)
            canResume -> host.getString(R.string.vi_connection_paused)+" · "+job.completed+" / "+total
            active!=null -> host.getString(R.string.vi_connection_route_active)
            ready -> host.getString(R.string.vi_connection_ready)
            proof?.pair()?.qualified()==true -> host.getString(R.string.vi_connection_recheck)
            proof!=null -> host.getString(R.string.vi_connection_keep_default)
            job.catalog?.candidates()?.isEmpty()==true -> host.getString(R.string.vi_connection_no_alternative)
            else -> ""
        }
        fun cost(id:String)=when(listData?.cost(id)){
            "subscription" -> host.getString(R.string.vi_connection_quota)
            "paid" -> host.getString(R.string.vi_connection_metered)
            "zero" -> host.getString(R.string.vi_connection_free)
            else -> host.getString(R.string.vi_connection_unknown_price)
        }
        if(depth==1){
            val colors=MaterialTheme.colorScheme
            Row(Modifier.fillMaxWidth().heightIn(min=60.dp)
                .semantics { contentDescription=title }
                .toggleable(value=opted,enabled=enabled,role=Role.Switch,onValueChange=::setPolicy),
                verticalAlignment=Alignment.CenterVertically){
                Text(status,Modifier.weight(1f),fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                Switch(checked=opted,onCheckedChange=null,enabled=enabled,colors=SwitchDefaults.colors(
                    checkedTrackColor=colors.onSurface,checkedThumbColor=colors.surface,
                    uncheckedTrackColor=colors.surface,uncheckedThumbColor=muted,uncheckedBorderColor=muted))
            }
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(vertical=14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text(host.getString(R.string.vi_connection_default),color=muted,fontSize=14.sp)
                Text(model,fontSize=19.sp,fontWeight=FontWeight.SemiBold)
                val approved=active
                if(approved==null){
                    Text(host.getString(if(opted)R.string.vi_connection_default_policy else R.string.vi_connection_off_policy),color=muted)
                }else{
                    Text(host.getString(R.string.vi_connection_research)+" · "+approved.catalog().label(approved.pair().candidate()))
                    val until=java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(
                        java.util.Date(System.currentTimeMillis()+(approved.catalog().checked()+600000L-now()).coerceAtLeast(0L)))
                    Text(host.getString(R.string.vi_connection_valid_until,until),color=muted)
                }
            }
            HorizontalDivider()
            val review=host.getString(if(proof!=null || job.busy || canResume)R.string.vi_connection_view_results else R.string.vi_connection_evaluate)
            Action(review,"",progress,enabled=enabled){
                if(!live.busy && job.stage==ResearchEvaluation.Stage.IDLE)ResearchEvaluation.start(host,expected)
                open(2,host.getString(R.string.vi_connection_evaluate))
            }
            return
        }
        if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text(host.getString(R.string.vi_connection_enable_title))},
            text={Text(proof?.let { it.catalog().label(it.pair().candidate())+" · "+cost(it.pair().candidate()) }.orEmpty()+"\n\n"+host.getString(R.string.vi_connection_enable_details))},
            dismissButton={TextButton(onClick={confirm=false}){Text(host.getString(R.string.vi_connection_cancel))}},
            confirmButton={TextButton(enabled=free && ready,onClick={
                val current=ResearchEvaluation.state.value
                if(ResearchEvaluation.opted(host,profile) && !current.busy && current.proof===proof && expected==host.gateway.defaultRevision() &&
                    ResearchRoute.enable(proof,current.catalog,profile,now()))active=proof
                confirm=false
            }){Text(host.getString(R.string.vi_connection_enable))}})
        if(selected.isNotEmpty())AlertDialog(onDismissRequest={selected=""},
            title={Text(if(resume)host.getString(R.string.vi_connection_resume_title) else host.getString(R.string.vi_connection_compare_title))},
            text={Text((job.catalog?.let { list ->
                list.label(list.current())+" · "+cost(list.current())+"\n"+list.label(selected)+" · "+cost(selected)
            } ?: host.getString(R.string.vi_connection_comparison))+"\n\n"+host.getString(R.string.vi_connection_compare_cost))},
            dismissButton={TextButton(onClick={selected=""}){Text(host.getString(R.string.vi_connection_cancel))}},
            confirmButton={TextButton(enabled=free,onClick={
                ResearchEvaluation.start(host,expected,selected,resume)
                selected=""
            }){Text(if(resume)host.getString(R.string.vi_connection_resume) else host.getString(R.string.vi_connection_compare))}})
        val offers=listData?.candidates().orEmpty().filterNot { ready && proof?.pair()?.candidate()==it }
        val running=job.stage==ResearchEvaluation.Stage.RUNNING
        val rows=rememberLazyListState()
        LaunchedEffect(failed) {
            // The inline error is above the viewport on longer catalogues.
            if(visible && failed && listData!=null && rows.canScrollBackward)
                android.widget.Toast.makeText(host,R.string.vi_connection_refresh_failed,android.widget.Toast.LENGTH_SHORT).show()
        }
        LazyColumn(Modifier.fillMaxSize(),state=rows) {
            item(key="heading") {
              Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(running) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(progress,Modifier.weight(1f),fontWeight=FontWeight.Medium)
                        TextButton(onClick={ResearchEvaluation.stop(profile)}){Text(host.getString(R.string.vi_connection_stop))}
                    }
                    Text(host.getString(R.string.vi_connection_sample_progress),fontSize=14.sp,color=muted)
                }else {
                    if(proof!=null){
                        val pair=proof.pair()
                        Text(progress,fontWeight=FontWeight.SemiBold,fontSize=18.sp)
                        @Composable fun result(id:String,score:ResearchTrial.Score){
                            Text(if(id==pair.current())host.getString(R.string.vi_connection_default)+" · "+label(id) else label(id),fontWeight=FontWeight.Medium)
                            val seconds=if(score.millis()<10)"<0.01 s" else java.lang.String.format(java.util.Locale.getDefault(),"%.2f s",score.millis()/1000.0)
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                                Text(host.getString(R.string.vi_connection_answers,score.correct(),ResearchTrial.TASKS))
                                if(score.receipts()>=0)Text(host.getString(R.string.vi_connection_receipts,score.receipts(),ResearchTrial.TASKS))
                                Text(seconds)
                            }
                            HorizontalDivider()
                        }
                        result(pair.current(),pair.baseline())
                        result(pair.candidate(),pair.alternative())
                        if(!pair.qualified())Text(host.getString(if(pair.alternative().correct()<ResearchTrial.TASKS)
                            R.string.vi_connection_need_all else R.string.vi_connection_need_speed),color=muted)
                        if(ready && active==null){
                            if(opted)Button(enabled=free,onClick={confirm=true}){Text(host.getString(R.string.vi_connection_use_candidate))}
                            else Text(host.getString(R.string.vi_connection_enable_first),color=muted)
                        }
                    }
                    if(active==null){
                        if(canResume && job.catalog?.candidates()?.contains(job.candidate)==true)
                            Button(enabled=free,onClick={resume=true;selected=job.candidate}){Text(if(job.completed==total)host.getString(R.string.vi_connection_recheck_saved) else host.getString(R.string.vi_connection_resume_compare))}
                        if(proof==null){
                            Text(host.getString(R.string.vi_connection_default),color=muted,fontSize=14.sp)
                            Text(listData?.let { label(it.current()) } ?: model,fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                            listData?.let { Text(cost(it.current()),color=muted) }
                            HorizontalDivider()
                        }
                        if(failed && listData==null)Text(when(job.reason){
                            "foreground","plan_background" -> host.getString(R.string.vi_connection_resume_help)
                            "auth","configuration" -> host.getString(R.string.vi_connection_check_settings)
                            "storage" -> host.getString(R.string.vi_connection_unreadable)
                            "unavailable" -> host.getString(R.string.vi_connection_load_failed)
                            "unsupported","protocol" -> host.getString(R.string.vi_connection_discovery_help)
                            "changed" -> host.getString(R.string.vi_connection_stale)
                            else -> host.getString(R.string.vi_connection_network_error)
                        },fontSize=15.sp,color=MaterialTheme.colorScheme.error)
                        if(offers.isNotEmpty())
                            Text(host.getString(R.string.vi_connection_compare_model),fontWeight=FontWeight.SemiBold,fontSize=18.sp)
                        if(discovery && listData==null) {
                            Text(host.getString(R.string.vi_connection_route_loading),color=muted)
                            repeat(3){
                                LinearProgressIndicator(progress={0f},modifier=Modifier.fillMaxWidth(.6f))
                            }
                        } else if(failed && listData!=null) {
                            Text(host.getString(R.string.vi_connection_catalog_cached),color=muted)
                        } else if(listData!=null && offers.isNotEmpty()) {
                            Text(host.getString(R.string.vi_connection_available_count,offers.size),color=muted)
                        }
                        listData?.let { list ->
                            list.issues().forEach { (name,reason) ->
                                val advice=when(reason){
                                    "incompatible","unsupported" -> host.getString(R.string.vi_connection_incompatible)
                                    "auth","configuration" -> host.getString(R.string.vi_connection_review_connection)
                                    "foreground","plan_background" -> host.getString(R.string.vi_connection_refresh_foreground)
                                    else -> host.getString(R.string.vi_connection_load_failed)
                                }
                                Text("${providerName(name)} · $advice",color=muted)
                            }
                            if(offers.isEmpty() && !discovery && !failed) Text(host.getString(
                                if(ready)R.string.vi_connection_no_alternative else R.string.vi_connection_no_alternative_help))
                        }
                    }
                }
              }
            }
            if(!running && active==null) items(offers,key={ "model:$it" }) { id ->
                Action(label(id),"",cost(id),enabled=free && job.catalog!=null && !failed){resume=false;selected=id}
                HorizontalDivider()
            }
        }
    }

    @Composable private fun Trial(expected:String,label:String,enabled:Boolean,running:Boolean,setRunning:(Boolean)->Unit) {
        val scope=rememberCoroutineScope()
        var confirm by remember { mutableStateOf(false) }
        var active by remember { mutableStateOf<Gateway?>(null) }
        var status by remember { mutableStateOf("") }
        fun stop(){
            active?.let { transport ->
                transport.cancelled=true
                transport.connection?.let { socket -> host.io.execute { socket.disconnect() } }
            }
        }
        DisposableEffect(enabled){
            onDispose { stop() }
        }
        TextButton(enabled=enabled && !running,onClick={confirm=true}){
            Text(host.getString(R.string.vi_connection_test_model))
        }
        if(status.isNotEmpty())Text(status,Modifier.semantics { liveRegion=LiveRegionMode.Polite },fontSize=14.sp)
        if(active!=null)TextButton(onClick={stop()}){Text(host.getString(R.string.vi_connection_stop_test))}
        if(confirm)AlertDialog(onDismissRequest={confirm=false},
            title={ Text(host.getString(R.string.vi_connection_test_title)) },
            text={ Text(label+"\n\n"+host.getString(R.string.vi_connection_test_cost)) },
            dismissButton={ TextButton(onClick={confirm=false}){ Text(host.getString(R.string.vi_connection_cancel)) } },
            confirmButton={ TextButton(enabled=enabled && !running,onClick={
                if(!confirm || active!=null)return@TextButton
                confirm=false
                val foreground=host.foregroundEpoch
                val transport=Gateway(host)
                active=transport
                setRunning(true)
                status=host.getString(R.string.vi_connection_testing)
                scope.launch {
                    try {
                        val result=withContext(Dispatchers.IO) {
                            transport.beginTurn()
                            fun guard(){
                                ensureActive()
                                check(!transport.cancelled && host.visible() && foreground==host.foregroundEpoch &&
                                    expected==transport.modelRevision() &&
                                    expected==transport.defaultRevision())
                            }
                            try {
                                RoutingTrial.run { request,wire ->
                                    guard()
                                    transport.responses(request,expected,wire,null,{},{}).also { guard() }
                                }
                            } finally { transport.endTurn() }
                        }
                        check(!transport.cancelled && expected==host.gateway.defaultRevision())
                        val summary=when(result.outcome()){
                            RoutingTrial.Outcome.PASSED -> host.getString(R.string.vi_connection_correct)
                            RoutingTrial.Outcome.WRONG_TOOL -> host.getString(R.string.vi_connection_wrong_tool)
                            else -> host.getString(R.string.vi_connection_wrong_answer)
                        }
                        status=summary+" · "+host.getString(R.string.vi_connection_replies, result.replies(), result.millis())
                    } catch(cancel:CancellationException){ throw cancel }
                    catch(_:Exception){
                        status=if(transport.cancelled)host.getString(R.string.vi_connection_test_stopped)
                            else host.getString(R.string.vi_connection_test_failed)
                    } finally { active=null;setRunning(false) }
                }
            }){ Text(host.getString(R.string.vi_connection_start_test)) } })
    }

    fun show(next: Runnable?) = show(next,null)
    fun showMedia(kind:String) = show(null,kind,true)
    fun restoreMedia(kind:String, fromSetup:Boolean) = show(null,kind.ifEmpty { null },fromSetup)

    private fun show(next: Runnable?,requested:String?,fromSetup:Boolean=false) {
        val title = host.getString(R.string.vi_connection_title)
        val initial=host.gateway.defaultRevision()
        if(initial.isEmpty()) {
            edit(title,null,null,next,initial)
            return
        }
        host.pages.open(title, privateInput = true,
            address = if (next == null) WindowRoute("connection","","",fromSetup) else null) { page ->
            if(fromSetup)SideEffect { page.onBack={page.dismiss();host.sessions.leaveMedia()} }
            var revision by remember { mutableStateOf(initial) }
            val expected=revision
            val colors = MaterialTheme.colorScheme
            val scope = rememberCoroutineScope()
            var profile by remember { mutableStateOf<org.json.JSONObject?>(null) }
            var others by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
            var failed by remember { mutableStateOf(false) }
            LaunchedEffect(expected) {
                try {
                    profile=withContext(Dispatchers.IO){host.gateway.editor(expected)}
                    others=withContext(Dispatchers.IO){ConnectionFolder.alternatives(host.gateway)}
                }catch(_:Exception){failed=true}
            }
            val cfg=profile
            if (cfg==null) {
                if(failed){Text(unavailable,color=colors.error);Folder(page,next)}
                else LinearProgressIndicator()
                return@open
            }
            val model=cfg.optString("model")
            val plan=cfg.optBoolean("chatgpt")
            val service=cfg.optString("displayName").ifBlank {
                if(plan) "ChatGPT" else
                if(cfg.optBoolean("preset")) "DeepSeek" else model.ifBlank { host.getString(R.string.vi_connection_custom_service) }
            }
            val planLabel=Regex("""ChatGPT · (?:(.+) · )?([a-f0-9]{6})(?: · [a-f0-9]{8})?""")
            val labels=(others.values+service).mapNotNull{planLabel.matchEntire(it)?.groupValues?.get(1)}
            fun suffix(name:String):String{
                val parts=planLabel.matchEntire(name)?.groupValues ?: return ""
                return if(parts[1].isBlank() || labels.count{it==parts[1]}>1)" · "+parts[2] else ""
            }
            var confirming by remember { mutableStateOf(false) }
            var switching by remember { mutableStateOf(false) }
            val folder = host.gateway.folderEnabled()
            fun update(selecting:Boolean=false,work:()->Unit) {
                if(switching || !page.isShowing)return
                switching=true
                confirming=false
                scope.launch {
                    try {
                        commit { work() }
                        if(page.isShowing){
                            page.dismiss()
                            if(selecting && next!=null && host.gateway.ready())next.run() else show(next)
                        }
                    }catch(_:Exception){host.message(if(folder)unavailable else host.getString(R.string.vi_connection_update_failed))}
                    finally{switching=false}
                }
            }
            var details by remember { mutableStateOf(false) }
            var checking by remember { mutableStateOf(false) }
            var checkResult by remember { mutableStateOf("") }
            val muted=colors.onSurfaceVariant
            Text(host.getString(R.string.vi_connection_agent),fontWeight=FontWeight.Medium,color=muted,fontSize=14.sp)
            fun shortName(name:String)=if(planLabel.matches(name))"ChatGPT" else name.replace(Regex(""" · [a-f0-9]{8}$"""),"")
            val current=if(plan)"ChatGPT" else service
            Column {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(enabled=!switching,role=Role.Button){details=!details;confirming=false}
                    .heightIn(min=60.dp).padding(vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Glyph("check",colors.onSurface,Modifier.size(20.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(current,fontWeight=FontWeight.SemiBold,fontSize=17.sp,lineHeight=23.sp)
                        Text(if(plan)host.getString(R.string.vi_connection_subscription) else host.getString(R.string.vi_connection_api_key),color=muted,fontSize=15.sp)
                    }
                    Glyph("arrow",muted,Modifier.size(16.dp).disclosureRotation(details))
                }
                if(host.running)Text(host.getString(R.string.vi_connection_apply_new),color=muted,fontSize=14.sp)
                CollapseBody(details){
                    Column {
                        if(plan) Account(service,suffix(service))
                        if(model.isNotBlank() && model!=service)Text(model)
                        if(checkResult.isNotEmpty())Text(checkResult)
                        var testing by remember { mutableStateOf(false) }
                        val state by ResearchEvaluation.state.collectAsState()
                        Trial(expected,current,!switching && !state.busy,testing){testing=it}

                        Action(if(checking)host.getString(R.string.vi_connection_checking_models) else host.getString(R.string.vi_connection_check_access),"connection",enabled=!checking&&!switching){
                            checking=true
                            scope.launch {
                                try {
                                    val count=withContext(Dispatchers.IO) {
                                        host.gateway.catalogSize(expected)
                                    }
                                    checkResult=if(count>0)host.getString(R.string.vi_connection_accessible) else host.getString(R.string.vi_connection_empty_catalogue)
                                } catch(e:Exception){
                                    checkResult=when((e as? ModelFailure)?.code){
                                        "auth","permission"->host.getString(R.string.vi_connection_denied)
                                        "folder"->unavailable
                                        else->host.getString(R.string.vi_connection_access_failed)
                                    }
                                } finally {checking=false}
                            }
                        }
                        val change=host.getString(R.string.vi_connection_edit)
                        Action(change,"connection",enabled=!switching){
                            confirming=false
                            edit(change,cfg,page,next,expected)
                        }
                        if(!plan && cfg.optBoolean("manualAllowed") && model.isNotBlank()){
                            val saved=cfg.getJSONArray("efforts")
                            EffortFallback(model,List(saved.length()){saved.getString(it)},!switching){levels->
                                update { host.gateway.saveEfforts(expected,levels) }
                            }
                        }
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            val disconnect = if(plan)host.getString(R.string.vi_connection_sign_out_remove) else host.getString(R.string.vi_connection_delete_current)
                            Action(disconnect,"delete",destructive=true,enabled=!switching){confirming=true}
                            if(confirming) {
                                val account=if(plan)planLabel.matchEntire(service)?.groupValues?.get(1).orEmpty().ifBlank{"ChatGPT"}+suffix(service) else service
                                ConfirmAction(disconnect,
                                    if(plan)host.getString(R.string.vi_connection_confirm_sign_out, account)
                                    else if(folder)host.getString(R.string.vi_connection_confirm_delete_folder, service)
                                    else host.getString(R.string.vi_connection_confirm_delete_local, service),
                                    if(plan)host.getString(R.string.vi_connection_sign_out) else host.getString(R.string.vi_connection_delete),host.getString(R.string.vi_connection_cancel),
                                    {confirming=false}) {
                                    if(page.isShowing && confirming && !switching){
                                        switching=true
                                        confirming = false
                                        scope.launch {
                                            try {
                                                val revoked=commit(stopRequests=true) { host.gateway.disconnect(expected) }
                                                if(plan && !revoked)host.message(host.getString(R.string.vi_connection_revoke_help))
                                            }
                                            catch (_: Exception) { switching=false; host.message(unavailable); return@launch }
                                            if(!page.isShowing)return@launch
                                            page.dismiss()
                                            show(next)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            if(failed)Text(unavailable,color=colors.error)
            Column {
                if(others.isNotEmpty()) Text(host.getString(R.string.vi_connection_switch_to),fontSize=14.sp,color=colors.onSurfaceVariant,fontWeight=FontWeight.Medium)
                others.forEach { (id,name) ->
                    val label=shortName(name)
                    val matches=others.values.filter { shortName(it)==label }
                    val display=if(matches.size>1 || label==current) label+" "+(matches.indexOf(name)+1) else label
                    Action(display,"connection",
                        hint=if(planLabel.matches(name))host.getString(R.string.vi_connection_subscription) else host.getString(R.string.vi_connection_api_key),enabled=!switching,singleHint=true){
                        update(selecting=true) { ConnectionFolder.store(host.gateway,expected,"",false,id) }
                    }
                }
                val add=host.getString(R.string.vi_connection_add)
                Action(add,"add",enabled=!switching){edit(add,null,page,next,expected)}
                if(switching)LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            HorizontalDivider()
            Column {
                val services=remember { host.skills.library.installed().mapNotNull { host.skills.module(it.id) as? ConnectionOptions } }
                key(expected) {
                    Routing(expected,!switching,model,page.active)
                    HorizontalDivider(Modifier.padding(vertical=10.dp))
                    var imageState by remember { mutableStateOf("") }
                    LaunchedEffect(page.active){
                        if(page.active) imageState=try {
                            val routes=withContext(Dispatchers.IO){host.gateway.imageRoutes(expected)}
                            when {
                                services.isEmpty() -> host.getString(R.string.vi_connection_no_adapter)
                                routes.optString("selected").isNotBlank() -> host.getString(R.string.vi_connection_configured)
                                routes.getJSONArray("choices").length()==0 -> host.getString(R.string.vi_connection_no_provider)
                                else -> host.getString(R.string.vi_connection_unset)
                            }
                        }catch(e:CancellationException){throw e}
                        catch(_:Exception){host.getString(R.string.vi_connection_unavailable)}
                    }
                    var media by remember { mutableStateOf<MediaPreferences.Selection?>(null) }
                    LaunchedEffect(page.active){
                        if(page.active)media=withContext(Dispatchers.IO){runCatching { MediaPreferences.read(host) }.getOrNull()}
                    }
                    var returning by remember { mutableStateOf(requested) }
                    // Never pass account labels, connection identifiers or endpoints into a chat.
                    val providers=(others.values.map { when {
                        planLabel.matches(it) -> "ChatGPT"
                        it=="DeepSeek" -> "DeepSeek"
                        else -> "API"
                    }} + if(plan)"ChatGPT" else if(cfg.optBoolean("preset"))"DeepSeek" else "API")
                        .groupingBy { it }.eachCount().entries.joinToString { "${it.key} ×${it.value}" }
                    val types=listOf(host.getString(R.string.vi_connection_image) to "photo",host.getString(R.string.vi_connection_video) to "video",
                        host.getString(R.string.vi_connection_audio) to "audio",host.getString(R.string.vi_connection_model_3d) to "layers")
                    for((name,icon) in types) {
                        val image=icon=="photo"
                        val kind=when(icon){"photo"->"image";"layers"->"3d";else->icon}
                        val label=when {
                            image && imageState==host.getString(R.string.vi_connection_configured) -> imageState
                            media?.valid?.containsKey(kind)==true -> host.getString(R.string.vi_connection_routine_selected)
                            !media?.pins?.get(kind).isNullOrBlank() -> host.getString(R.string.vi_connection_review)
                            image -> imageState
                            else -> host.getString(R.string.vi_connection_unset)
                        }
                        fun openMedia(){
                            host.pages.open(name, privateInput=true,
                                address=if(next==null) WindowRoute("connection",kind,"",fromSetup) else null){ child ->
                                if(!image || services.isEmpty()){
                                    MediaPicker(child,kind,name,icon,providers)
                                    return@open
                                }
                                var routes by remember { mutableStateOf<JSONObject?>(null) }
                                var routeFailed by remember { mutableStateOf(false) }
                                var reload by remember { mutableIntStateOf(0) }
                                LaunchedEffect(reload){
                                    routeFailed=false
                                    try { routes=withContext(Dispatchers.IO){host.gateway.imageRoutes(expected)} }
                                    catch(e:CancellationException){throw e}
                                    catch(_:Exception){routeFailed=true}
                                }
                                val data=routes
                                if(data==null){
                                    if(routeFailed)OutlinedButton(onClick={reload++}){Text(host.getString(R.string.vi_connection_retry))}
                                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                                    return@open
                                }
                                if(data.getJSONArray("choices").length()==0 && data.optString("selected").isEmpty()){
                                    MediaPicker(child,kind,name,icon,providers)
                                    return@open
                                }
                                var saving by remember { mutableStateOf(false) }
                                Column(Modifier.testTag("media-setup/route")){
                                services.forEach { option ->
                                    option.Options(zh,!saving,{data.put("revision",Gateway.hash(expected.toByteArray()))}) { route,modelName ->
                                        if(!saving && child.isShowing){
                                            saving=true
                                            switching=true
                                            scope.launch {
                                                try{
                                                    // The image binding is part of the sealed connection revision.
                                                    revision=commit {
                                                        synchronized(ConnectionFolder::class.java){
                                                            host.gateway.setImageRoute(expected,route,modelName)
                                                            host.gateway.defaultRevision()
                                                        }
                                                    }
                                                    if(child.isShowing)child.dismiss()
                                                }catch(e:CancellationException){throw e}
                                                catch(_:Exception){host.message(unavailable)}
                                                finally{saving=false;switching=false}
                                            }
                                        }
                                    }
                                }
                                }
                            }
                        }
                        Destination(name,icon,label,!switching,::openMedia)
                        LaunchedEffect(kind,returning){
                            if(returning==kind && page.isShowing){
                                returning=null
                                if(page.view.translationX==0f)openMedia()
                                else page.onEntered={if(page.isShowing)openMedia()}
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical=10.dp))
                }
                Folder(page,next,!switching)
            }

        }
    }

    @Composable private fun MediaPicker(page:AppPage,kind:String,title:String,icon:String,providers:String) {
        val scope=rememberCoroutineScope()
        var state by remember { mutableStateOf<MediaPreferences.Selection?>(null) }
        var options by remember { mutableStateOf(emptyList<MediaPreferences.Choice>()) }
        var refresh by remember { mutableIntStateOf(0) }
        var busy by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf("") }
        var existing by remember { mutableStateOf("") }
        LaunchedEffect(refresh,page.active){
            if(!page.active)return@LaunchedEffect
            busy=true
            error=""
            try {
                val (selection,choices)=withContext(Dispatchers.IO){
                    MediaPreferences.read(host) to MediaPreferences.choices(host,kind)
                }
                state=selection
                options=choices
                existing=host.sessions.mediaChat(selection.workspace,kind)
            }catch(e:CancellationException){ throw e }
            catch(_:Exception){ error=host.getString(R.string.vi_connection_workspace_access) }
            finally{busy=false}
        }
        var starting by remember { mutableStateOf(false) }
        val selection=state
        val screen=when {
            error.isNotEmpty()->"media-setup/failed"
            starting->"media-setup/pending"
            busy->"media-setup/checking"
            !selection?.pins?.get(kind).isNullOrEmpty() && selection?.valid?.get(kind)==null->"media-setup/stale"
            options.isNotEmpty()->if(selection?.valid?.containsKey(kind)==true)"media-setup/chosen" else "media-setup/found"
            existing=="cancelled"->"media-setup/cancelled"
            existing.isNotEmpty()->"media-setup/resume"
            else->when(kind){
                "video"->"media-setup/video"
                "audio"->"media-setup/audio"
                "image"->"media-setup/image"
                else->"media-setup/3d"
            }
        }
        fun choose(item:MediaPreferences.Choice?){
            if(busy || selection==null)return
            busy=true
            scope.launch {
                try {
                    withContext(Dispatchers.IO){MediaPreferences.save(host,selection,kind,item)}
                    if(page.isShowing)page.dismiss()
                }catch(e:CancellationException){throw e}
                catch(_:Exception){error=host.getString(R.string.vi_connection_routine_error)}
                finally{busy=false}
            }
        }
        Column(Modifier.testTag(screen),verticalArrangement=Arrangement.spacedBy(12.dp)){
            if(options.isNotEmpty())Text(host.getString(R.string.vi_connection_workspace_routine),style=MaterialTheme.typography.titleMedium)
            if(error.isNotEmpty()){
                Text(error,color=MaterialTheme.colorScheme.error)
                OutlinedButton(onClick={refresh++}){Text(host.getString(R.string.vi_connection_retry))}
            }else if(busy){
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }else if(selection!=null){
                val selected=selection.valid[kind]
                val pinned=!selection.pins[kind].isNullOrEmpty()
                if(pinned && selected==null)Text(host.getString(R.string.vi_connection_routine_changed),color=MaterialTheme.colorScheme.error)
                if(options.isEmpty()){
                    val resume=existing.isNotBlank() && existing!="cancelled"
                    val heading=if(resume)host.getString(R.string.vi_connection_finish_setup)
                        else host.getString(R.string.vi_connection_routine_empty,if(zh || kind=="3d")title else kind)
                    val ink=MaterialTheme.colorScheme.onSurface
                    Box(Modifier.fillMaxWidth().padding(top=40.dp),contentAlignment=Alignment.TopCenter){
                        Column(Modifier.widthIn(max=320.dp),horizontalAlignment=Alignment.CenterHorizontally){
                            Surface(shape=androidx.compose.foundation.shape.CircleShape,color=ink.copy(alpha=.06f)){
                                Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){ Glyph(icon,ink,Modifier.size(24.dp)) }
                            }
                            Spacer(Modifier.height(16.dp))
                            Text(heading,fontSize=22.sp,lineHeight=28.sp,fontWeight=FontWeight.SemiBold,
                                textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                            Spacer(Modifier.height(8.dp))
                            Text(host.getString(if(resume)R.string.vi_connection_setup_return else R.string.vi_connection_routine_setup),
                                fontSize=15.sp,lineHeight=21.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                            Spacer(Modifier.height(24.dp))
                            Button(onClick={
                                if(!busy && !starting && page.isShowing){
                                    starting=true
                                    try {
                                        host.sessions.mediaSetup(selection.workspace,kind,heading,
                                            host.getString(R.string.vi_connection_setup_goal,kind,providers))
                                    }catch(_:Exception){error=host.getString(R.string.vi_connection_workspace_access)}
                                    finally{if(page.isShowing)starting=false}
                                }
                            },enabled=!starting,modifier=Modifier.heightIn(min=48.dp),colors=ButtonDefaults.buttonColors(containerColor=ink,contentColor=MaterialTheme.colorScheme.surface)){
                                Text(host.getString(if(resume)R.string.vi_connection_resume_setup else R.string.vi_connection_agent_setup))
                            }
                        }
                    }
                }else{
                    Text(host.getString(R.string.vi_connection_routine_help),color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if(options.isNotEmpty() || pinned){
                    Column(Modifier.selectableGroup()){
                        Row(Modifier.fillMaxWidth().selectable(!pinned,role=Role.RadioButton){
                            if(pinned)choose(null)
                        }.padding(vertical=14.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            RadioButton(!pinned,onClick=null)
                            Text(host.getString(R.string.vi_connection_no_preference))
                        }
                        for(item in options)Row(Modifier.fillMaxWidth().selectable(item==selected,role=Role.RadioButton){choose(item)}.padding(vertical=12.dp),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            RadioButton(item==selected,onClick=null)
                            Column(Modifier.weight(1f)){
                                Text(item.name,fontWeight=FontWeight.Medium)
                                Text(item.description,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun edit(title: String, cfg: org.json.JSONObject?, parent: AppPage?, next: Runnable?, expected:String) {
        host.pages.open(title, paged=cfg==null, privateInput=true) { page ->
            val add=parent!=null && cfg==null
            var saving by remember { mutableStateOf(false) }
            fun done() {
                if(!page.isShowing)return
                (parent ?: page).dismiss()
                if (next != null) next.run() else { show(null); host.message(
                    host.getString(R.string.vi_connection_saved)) }
            }
            if(cfg!=null) {
                if(cfg.optBoolean("chatgpt")) PlanEditor(page,cfg,expected,false,saving,{saving=it},::done)
                else KeyEditor(page,cfg,expected,false,!cfg.optBoolean("preset"),next,saving,{saving=it},::done)
            } else {
                val focus=LocalFocusManager.current
                var tab by remember { mutableIntStateOf(0) }
                PageTabs(listOf("ChatGPT","DeepSeek",host.getString(R.string.vi_connection_custom)),enabled=!saving,
                    onChange={tab=it;focus.clearFocus()}) { index ->
                    if(index==0) PlanEditor(page,null,expected,add,saving,{saving=it},::done,tab==0)
                    else KeyEditor(page,null,expected,add,index==2,next,saving,{saving=it},::done)
                    if(parent==null) Folder(page,next,!saving)
                }
            }
        }
    }

    // Each pager child owns its input. Never save secrets through saved instance state.
    @Composable private fun KeyEditor(page:AppPage,cfg:JSONObject?,expected:String,add:Boolean,custom:Boolean,
        next:Runnable?,saving:Boolean,setSaving:(Boolean)->Unit,done:()->Unit) {
            val focus=LocalFocusManager.current
            val canKeepChat=custom && add && next==null && expected.isNotEmpty()
            var switchChat by remember(canKeepChat){mutableStateOf(!canKeepChat)}
            var displayName by remember { mutableStateOf(cfg?.optString("displayName").orEmpty()) }
            val label=remember { FocusRequester() }
            var token by remember(custom) { mutableStateOf("") }
            var url by remember { mutableStateOf(cfg?.optString("url").orEmpty()) }
            var name by remember(custom) { mutableStateOf(if(cfg!=null&&custom!=cfg.optBoolean("preset"))cfg.optString("model") else "") }
            var pin by remember { mutableStateOf("") }
            var advanced by remember { mutableStateOf(false) }
            var options by remember { mutableStateOf(cfg!=null) }
            val address = remember { FocusRequester() }
            val model = remember { FocusRequester() }
            val credential = remember { FocusRequester() }
            val certificate = remember { FocusRequester() }
            var error by remember(custom) { mutableStateOf<String?>(null) }
            var failed by remember(custom) { mutableStateOf<FocusRequester?>(null) }
            fun invalid(field: FocusRequester?, message: String) {
                if(field===label)options=true
                error = message
                failed = field
                if(field==null)focus.clearFocus()
            }
            val scope = rememberCoroutineScope()

            fun save() {
                if (saving) return
                if (!page.isShowing) return
                if (custom && url.isBlank())
                    return invalid(address, host.getString(R.string.vi_connection_https_required))
                if(displayName.trim().length>100)return invalid(label,host.getString(R.string.vi_connection_name_limit))
                if (token.isBlank() && cfg==null)
                    return invalid(credential, host.getString(R.string.vi_connection_missing_key))
                setSaving(true)
                val endpoint = if (custom) url.trim() else ""
                val secret = token.trim()
                val selected = name.trim()
                val fingerprint = if (custom) pin.trim() else ""
                val profileName=displayName.trim()
                scope.launch {
                    try {
                        commit { host.gateway.configure(expected, add, endpoint, secret, selected, fingerprint, profileName,canKeepChat && !switchChat) }
                    } catch (e: Exception) {
                        when {
                            custom && (e is MalformedURLException ||
                                e is IOException && e.message == "Enter a full HTTPS URL without credentials or query") ->
                                invalid(address, host.getString(R.string.vi_connection_invalid_url))
                            custom && e is IOException && e.message == "Use a SHA-256 certificate fingerprint" -> {
                                advanced = true
                                failed = certificate
                                error = host.getString(R.string.vi_connection_invalid_pin)
                            }
                            e.message=="A credential is required" -> invalid(credential,host.getString(R.string.vi_connection_new_key_required))
                            e.message=="Invalid connection label" -> invalid(label,host.getString(R.string.vi_connection_secret_in_name))
                            e is ModelFailure && host.gateway.folderEnabled() -> invalid(null, unavailable)
                            else -> invalid(null, host.getString(R.string.vi_connection_save_failed))
                        }
                        return@launch
                    } finally { setSaving(false) }
                    token = ""
                    done()
                }
            }

            if(custom){
                Field(host.getString(R.string.vi_connection_name),displayName,label,KeyboardType.Text,
                    error.takeIf{failed===label},address){displayName=it;error=null}
                Field(host.getString(R.string.vi_connection_endpoint), url, address, KeyboardType.Uri,
                    error.takeIf { failed === address }, model) { url = it; error = null }
                Field(host.getString(R.string.vi_connection_model_name),name,model,KeyboardType.Ascii,null,credential){name=it;error=null}
            }
            val keyLabel=if(cfg!=null)host.getString(R.string.vi_connection_keep_key)
                else if(custom)host.getString(R.string.vi_connection_token) else host.getString(R.string.vi_connection_deepseek_key)
            Field(keyLabel, token, credential, KeyboardType.Password, error.takeIf { failed === credential },
                if (custom && advanced) certificate else null, ::save) { token = it; error = null }
            if(!custom) {
                Row(Modifier.fillMaxWidth().clickable(enabled=!saving,role=Role.Button){
                    focus.clearFocus()
                    options=!options
                }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(host.getString(R.string.vi_connection_name_model),Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Glyph("arrow",MaterialTheme.colorScheme.onSurfaceVariant,Modifier.size(18.dp).disclosureRotation(options))
                }
                CollapseBody(options){
                    Column {
                        Field(host.getString(R.string.vi_connection_name),displayName,label,KeyboardType.Text,
                            error.takeIf{failed===label},model){displayName=it;error=null}
                        Field(host.getString(R.string.vi_connection_deepseek_model),
                            name,model,KeyboardType.Ascii,null,null,::save){name=it;error=null}
                    }
                }
            }
            if (custom) {
                val colors = MaterialTheme.colorScheme
                Column {
                    Row(Modifier.fillMaxWidth().clickable(enabled=!saving,role=Role.Button) {
                        focus.clearFocus()
                        advanced = !advanced
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(host.getString(R.string.vi_connection_advanced), Modifier.weight(1f), color = colors.onSurfaceVariant)
                        Glyph("arrow", colors.onSurfaceVariant, Modifier.size(18.dp).disclosureRotation(advanced))
                    }
                    CollapseBody(advanced) {
                        val caption=if(cfg?.optBoolean("pinned")==true)host.getString(R.string.vi_connection_keep_pin)
                            else host.getString(R.string.vi_connection_pin)
                        Field(caption,pin,certificate,KeyboardType.Ascii,error.takeIf { failed === certificate },null,::save){
                            pin=it;error=null
                        }
                    }
                }
            }
            error?.takeIf { failed == null }?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if(canKeepChat) Row(Modifier.fillMaxWidth().toggleable(switchChat,enabled=!saving,role=Role.Checkbox){
                switchChat=it
            }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Checkbox(switchChat,null,enabled=!saving)
                Text(host.getString(R.string.vi_connection_switch_chat))
            }
            Button(enabled = !saving, onClick = ::save, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("saveConnection")) {
                Text(if(saving)host.getString(R.string.vi_connection_saving) else if (next == null) host.getString(R.string.vi_connection_save_connection) else host.getString(R.string.vi_connection_save_continue))
            }
    }

    internal fun manageUsage() {
        try {
            host.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/settings/usage")))
        } catch(_:Exception) { host.message(host.getString(R.string.vi_connection_usage_help)) }
    }
    @Composable private fun Account(label:String,suffix:String="") {
        val colors=MaterialTheme.colorScheme
        val name=label.removePrefix("ChatGPT · ").takeUnless { it=="ChatGPT" }.orEmpty()
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(2.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(host.getString(R.string.vi_connection_plan)+suffix,Modifier.weight(1f),fontSize=17.sp,
                    lineHeight=22.sp,fontWeight=FontWeight.SemiBold)
                TextButton(onClick=::manageUsage,contentPadding=PaddingValues(horizontal=6.dp)){
                    Text(host.getString(R.string.vi_connection_usage),color=colors.onSurface)
                }
            }
            if(name.isNotEmpty())Text(name.substringBeforeLast(" · ").ifBlank{name},fontSize=14.sp,lineHeight=20.sp,
                color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.MiddleEllipsis)
        }
    }

    private fun catalogMessage(code:String)=when(code){
        "auth"->host.getString(R.string.vi_connection_sign_in_models)
        "permission"->host.getString(R.string.vi_connection_catalogue_denied)
        "plan_unavailable"->host.getString(R.string.vi_connection_plan_ineligible)
        "plan_limit"->host.getString(R.string.vi_connection_plan_limit)
        "rate_limit"->host.getString(R.string.vi_connection_rate_limit)
        "network"->host.getString(R.string.vi_connection_offline)
        "timeout"->host.getString(R.string.vi_connection_timeout)
        "tls"->host.getString(R.string.vi_connection_verify_failed)
        "format"->host.getString(R.string.vi_connection_catalogue_invalid)
        "too_large"->host.getString(R.string.vi_connection_catalogue_large)
        "empty"->host.getString(R.string.vi_connection_catalogue_empty)
        "foreground"->host.getString(R.string.vi_connection_foreground_required)
        else->host.getString(R.string.vi_connection_service_down)
    }

    @Composable private fun Pending(label:String){
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).semantics{liveRegion=LiveRegionMode.Polite},
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp,color=MaterialTheme.colorScheme.onSurface)
            Text(label,fontSize=15.sp,lineHeight=21.sp)
        }
    }

    @Composable private fun ModelPicker(choices:List<Pair<String,String>>,model:String,enabled:Boolean,choose:(String)->Unit){
        val colors=MaterialTheme.colorScheme
        var expanded by remember(choices){mutableStateOf(false)}
        val selected=choices.find{it.first==model}
        fun title(item:Pair<String,String>)=if(choices.count{it.second==item.second}>1)
            item.second+" · "+item.first else item.second
        Column {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled=enabled,
                role=Role.Button){expanded=!expanded}.heightIn(min=58.dp).padding(vertical=6.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Glyph("layers",colors.onSurface,Modifier.size(20.dp))
                Column(Modifier.weight(1f)){
                    Text(host.getString(R.string.vi_connection_model),color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
                    Text(selected?.let(::title)?:host.getString(R.string.vi_connection_choose_model),fontSize=16.sp,
                        lineHeight=22.sp,fontWeight=FontWeight.Medium)
                }
                Glyph("arrow",colors.onSurfaceVariant,Modifier.size(18.dp).disclosureRotation(expanded))
            }
            CollapseBody(expanded){
                Column(Modifier.fillMaxWidth().selectableGroup()){
                    choices.forEach { item->
                        val on=item.first==model
                        Row(Modifier.fillMaxWidth().selectable(on,enabled=enabled,role=Role.RadioButton){
                            choose(item.first);expanded=false
                        }.heightIn(min=48.dp).padding(start=32.dp,end=4.dp,top=8.dp,bottom=8.dp),
                            verticalAlignment=Alignment.CenterVertically){
                            Text(title(item),Modifier.weight(1f),fontSize=15.sp,lineHeight=21.sp,
                                fontWeight=if(on)FontWeight.SemiBold else FontWeight.Normal)
                            if(on)Glyph("check",colors.onSurface,Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    private fun revoke(record:JSONObject?) {
        if(record==null)return
        CoroutineScope(Dispatchers.IO).launch {
            if(!ChatGptOAuth.revoke(record)) withContext(Dispatchers.Main) {
                if(host.hasWindow())host.message(host.getString(R.string.vi_connection_sign_out_failed))
            }
        }
    }

    @Composable private fun PlanEditor(page:AppPage,cfg:JSONObject?,expected:String,add:Boolean,
        saving:Boolean,setSaving:(Boolean)->Unit,done:()->Unit,visible:Boolean=true) {
        val colors=MaterialTheme.colorScheme
        val scope=rememberCoroutineScope()
        var committing by remember { mutableStateOf(false) }
        var login by remember { mutableStateOf<ChatGptOAuth?>(null) }
        var draft by remember { mutableStateOf<JSONObject?>(null) }
        var accounts by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
        var chosen by remember { mutableStateOf<JSONObject?>(null) }
        var consent by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        var background by remember { mutableStateOf(cfg?.optBoolean("background")==true) }
        var model by remember { mutableStateOf(cfg?.optString("model").orEmpty()) }
        var choices by remember { mutableStateOf<List<Pair<String,String>>>(emptyList()) }
        var refresh by remember { mutableIntStateOf(0) }
        var loading by remember { mutableStateOf(cfg!=null) }
        var failure by remember { mutableStateOf("") }
        var status by remember { mutableIntStateOf(0) }
        var identifying by remember { mutableStateOf(false) }
        val linked=cfg!=null || draft!=null
        val busy=login!=null || saving || identifying
        DisposableEffect(page) {
            onDispose {
                login?.cancel()
                if(!committing){revoke(draft);draft=null}
            }
        }
        LaunchedEffect(visible,page.active) { if(!visible || !page.active)login?.cancel() }
        LaunchedEffect(page) {
            if(cfg==null)try {
                accounts=withContext(Dispatchers.IO){host.gateway.planAccounts()}
            }catch(_:Exception){error=host.getString(R.string.vi_connection_accounts_failed)}
        }
        LaunchedEffect(draft,refresh) {
            if(!linked)return@LaunchedEffect
            val current=draft
            loading=true
            failure="";status=0
            choices=emptyList()
            try {
                // The loopback callback can arrive while the browser is still on top.
                val resumeStart=android.os.SystemClock.elapsedRealtime()
                host.lifecycle.currentStateFlow.first { it==androidx.lifecycle.Lifecycle.State.RESUMED }
                ChatGptOAuth.timing("catalog_resume",resumeStart)
                val items=withContext(Dispatchers.IO){
                    val models=host.gateway.planModels(current)
                    List(models.length()){i->
                        val item=models.getJSONObject(i)
                        val slug=item.getString("slug")
                        slug to item.optString("display_name").ifBlank{slug}
                    }.filter{it.first.isNotBlank()}.distinctBy{it.first}
                }
                choices=items
                if(items.isEmpty())failure="empty"
                else if(items.none{it.first==model})model=if(cfg==null)items.first().first else ""
            }catch(cancel:CancellationException){throw cancel}
            catch(e:Exception){failure=PlanCatalog.failure(e);status=PlanCatalog.status(e)}
            finally {loading=false}
        }
        fun signIn() {
            if(busy || !page.isShowing || !visible)return
            val activity=host.baseContext as? android.app.Activity ?: return
            error=""
            try {
                val registration=draft ?: chosen ?: host.gateway.planRegistration(expected,add)
                login=ChatGptOAuth.start(activity,registration,consent || linked){record,reason->
                    val stage=login?.stage().orEmpty()
                    login=null
                    if(!page.isShowing || !visible){revoke(record);return@start}
                    if(record==null){
                        error=when(reason){
                            "cancelled"->""
                            "identity"->host.getString(R.string.vi_connection_account_mismatch)
                            "access_denied"->host.getString(R.string.vi_connection_auth_declined)
                            "browser"->host.getString(R.string.vi_connection_browser_required)
                            "timeout"->if(stage=="callback") host.getString(R.string.vi_connection_browser_silent)
                                else host.getString(R.string.vi_connection_auth_timeout)
                            else->host.getString(R.string.vi_connection_auth_failed)
                        }
                        if(reason !in setOf("access_denied","identity","browser","timeout") && error.isNotEmpty() && reason.matches(Regex("[a-z_]{1,32}")))
                            error += " · $stage/$reason"
                    } else {
                        identifying=true
                        scope.launch(start=CoroutineStart.UNDISPATCHED) {
                            var retained=false
                            try {
                                withContext(Dispatchers.IO){host.gateway.planIdentity(record)}
                                if(!page.isShowing)return@launch
                                if(ChatGptOAuth.canUsePlan(record)){
                                    loading=true
                                    draft=record
                                    retained=true
                                } else {
                                    chosen=JSONObject(record,arrayOf("client_id","issuer","subject","email","label"))
                                    if(cfg==null)accounts=accounts.filterNot{it.optString("client_id")==record.optString("client_id")}+chosen!!
                                    consent=true
                                    error=host.getString(R.string.vi_connection_plan_missing)
                                }
                            } catch(_:Exception) {
                                error=host.getString(R.string.vi_connection_account_save_failed)
                            } finally {
                                if(!retained)revoke(record)
                                identifying=false
                            }
                        }
                    }
                }
            }catch(_:Exception){error=host.getString(R.string.vi_connection_reopen)}
        }
        // A catalogue outage must not prevent withdrawing consent on an existing account.
        // Keep the stored model untouched and never infer a new capability from cached data.
        val validChoice=!loading && choices.any{it.first==model}
        val withdrawing=cfg?.optBoolean("background")==true && !background && draft==null
        fun save() {
            if(busy || !visible || !page.isShowing || (!validChoice && !withdrawing))return
            val record=draft
            val selected=if(validChoice)model else cfg!!.getString("model")
            val allow=background
            committing=true
            setSaving(true)
            scope.launch(start=CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    try {
                        commit {host.gateway.savePlan(expected,add,record,selected,allow)}
                        if(!page.isShowing){draft=null;return@withContext}
                        val welcome=record!=null && withContext(Dispatchers.IO){
                            runCatching {
                                val first=host.versions.get("chatgpt.welcome","").isEmpty()
                                if(first)host.versions.put("chatgpt.welcome","seen")
                                first
                            }.getOrDefault(false)
                        }
                        draft=null
                        if(!page.isShowing)return@withContext
                        done()
                        if(welcome && host.hasWindow()){
                            Modal(host).setTitle(host.getString(R.string.vi_connection_signed_in))
                                .setMessage(host.getString(R.string.vi_connection_plan_terms))
                                .setNegativeButton("",null)
                                .setPositiveButton(host.getString(R.string.vi_connection_got_it),null).show()
                        }
                    } catch(_:Exception) {
                        if(draft==null && record!=null)done()
                        else {
                            error=host.getString(R.string.vi_connection_change_failed)
                            if(!page.isShowing){revoke(record);draft=null}
                        }
                    } finally {committing=false;setSaving(false)}
                }
            }
        }
        val authorizing=login!=null || identifying
        val needsGrant=failure=="auth"
        val restricted=failure=="permission" || failure=="plan_unavailable"
        val reauthorize=host.getString(R.string.vi_connection_reauthorize)
        val ink=colors.onSurface
        val muted=colors.onSurfaceVariant
        val primary=ButtonDefaults.buttonColors(containerColor=ink,contentColor=colors.surface)
        Column(Modifier.fillMaxWidth().animateContentSize(tween(175)),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            if(linked){
                Account(draft?.optString("email").orEmpty().ifBlank{cfg?.optString("displayName").orEmpty()})
                HorizontalDivider()
            } else {
                Column(Modifier.padding(top=6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(host.getString(R.string.vi_connection_use_plan),fontSize=20.sp,
                        lineHeight=26.sp,fontWeight=FontWeight.SemiBold)
                    Text(host.getString(R.string.vi_connection_eligibility_terms),
                        color=muted,fontSize=15.sp,lineHeight=21.sp)
                }
            }
            if(authorizing){
                if(identifying)Pending(host.getString(R.string.vi_connection_checking_account))
                else {
                    val active=login
                    var phase by remember(active){mutableStateOf(active?.stage())}
                    LaunchedEffect(active){
                        while(active!=null && login===active){
                            phase=active.stage()
                            kotlinx.coroutines.delay(350)
                        }
                    }
                    Pending(when(phase){
                        "token" -> host.getString(R.string.vi_connection_checking_auth)
                        "identity" -> host.getString(R.string.vi_connection_verifying_account)
                        else -> host.getString(R.string.vi_connection_waiting_browser)
                    })
                    OutlinedButton(onClick={login?.cancel()},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){
                        Text(host.getString(R.string.vi_connection_cancel_login))
                    }
                }
                return@Column
            }
            if(linked){
                when{
                    loading->Pending(host.getString(R.string.vi_connection_loading_models))
                    failure.isNotEmpty()->Column(Modifier.fillMaxWidth().semantics{liveRegion=LiveRegionMode.Polite},
                        verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            Glyph("layers",ink,Modifier.size(20.dp))
                            Text(host.getString(R.string.vi_connection_models_unavailable),Modifier.weight(1f),
                                fontWeight=FontWeight.Medium,fontSize=16.sp,lineHeight=22.sp)
                            if(status>0)Text("HTTP $status",color=muted,fontSize=13.sp)
                        }
                        Text(catalogMessage(failure),Modifier.padding(start=32.dp),color=muted,
                            fontSize=14.sp,lineHeight=20.sp)
                        if(cfg!=null && model.isNotBlank())Text(host.getString(R.string.vi_connection_saved_model, model),
                            Modifier.padding(start=32.dp),color=muted,fontSize=14.sp,lineHeight=20.sp)
                        if(needsGrant)Button(onClick=::signIn,enabled=!busy,colors=primary,
                            modifier=Modifier.fillMaxWidth().padding(top=6.dp).heightIn(min=48.dp)){Text(reauthorize)}
                        else if(!restricted)Button(onClick={
                            if(!loading){error="";loading=true;refresh++}
                        },enabled=!busy,colors=primary,modifier=Modifier.fillMaxWidth().padding(top=6.dp)
                            .heightIn(min=48.dp).testTag("retryPlanModels")){
                            Text(host.getString(R.string.vi_connection_retry_models))
                        }
                    }
                    choices.isNotEmpty()->ModelPicker(choices,model,!busy){model=it;error=""}
                }
                if(choices.isNotEmpty() || (cfg?.optBoolean("background")==true && draft==null)){
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().toggleable(background,enabled=!busy,role=Role.Switch){background=it}
                        .heightIn(min=56.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                            Text(host.getString(R.string.vi_connection_background),fontWeight=FontWeight.Medium,fontSize=16.sp,lineHeight=22.sp)
                            Text(host.getString(R.string.vi_connection_background_help),color=muted,fontSize=14.sp,lineHeight=20.sp)
                        }
                        Switch(background,null,enabled=!busy,colors=SwitchDefaults.colors(checkedTrackColor=ink,
                            checkedThumbColor=colors.surface,uncheckedTrackColor=colors.surfaceVariant,
                            uncheckedThumbColor=muted,uncheckedBorderColor=colors.outline))
                    }
                }
                if(error.isNotBlank())Text(error,Modifier.semantics{liveRegion=LiveRegionMode.Polite},
                    color=colors.error,fontSize=14.sp,lineHeight=20.sp)
                if(validChoice || withdrawing)Button(onClick=::save,enabled=!busy,
                    colors=if(validChoice)primary else ButtonDefaults.buttonColors(containerColor=colors.surfaceVariant,contentColor=ink),
                    modifier=Modifier.fillMaxWidth().heightIn(min=50.dp).testTag("saveConnection")){
                    Text(if(saving)host.getString(R.string.vi_connection_saving) else if(!validChoice)host.getString(R.string.vi_connection_withdraw)
                        else host.getString(R.string.vi_connection_save_connection))
                }
                if(!needsGrant && !restricted && !loading && cfg!=null && draft==null){
                    TextButton(onClick=::signIn,enabled=!busy,modifier=Modifier.align(Alignment.CenterHorizontally)){
                        Text(reauthorize,color=ink)
                    }
                }
                if(draft!=null)TextButton(onClick={
                    val old=draft
                    draft=null
                    choices=emptyList();failure="";status=0;error=""
                    model=cfg?.optString("model").orEmpty()
                    background=cfg?.optBoolean("background")==true
                    loading=cfg!=null
                    revoke(old)
                },enabled=!busy,modifier=Modifier.align(Alignment.CenterHorizontally)){
                    Text(if(cfg==null)host.getString(R.string.vi_connection_sign_out) else host.getString(R.string.vi_connection_discard),color=ink)
                }
                return@Column
            }
            if(accounts.isNotEmpty()){
                Column(Modifier.selectableGroup()){
                    Text(host.getString(R.string.vi_connection_sign_in_again),color=colors.onSurfaceVariant)
                    (accounts+listOf<JSONObject?>(null)).forEach { account->
                        Row(Modifier.fillMaxWidth().selectable(account===chosen,enabled=!busy,role=Role.RadioButton){
                            chosen=account;consent=false;error=""
                        }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(if(account==null)host.getString(R.string.vi_connection_another_account) else
                                account.optString("email").ifBlank{account.optString("label").ifBlank{"ChatGPT "+(accounts.indexOf(account)+1)}},
                                Modifier.weight(1f),maxLines=1,overflow=TextOverflow.MiddleEllipsis)
                            RadioButton(account===chosen,null,enabled=!busy)
                        }
                    }
                }
            }
            Text(host.getString(R.string.vi_connection_data_notice),
                color=muted,fontSize=14.sp,lineHeight=20.sp)
            if(error.isNotBlank())Text(error,Modifier.semantics{liveRegion=LiveRegionMode.Polite},
                color=colors.error,fontSize=14.sp,lineHeight=20.sp)
            Button(onClick=::signIn,enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),colors=primary){
                Text(if(consent)reauthorize else "Continue with ChatGPT")
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    requester: FocusRequester,
    keyboard: KeyboardType,
    error: String?,
    next: FocusRequester?,
    save: () -> Unit = {},
    onEdit: (String) -> Unit
) {
    val anchor=remember { BringIntoViewRequester() }
    LaunchedEffect(error) {
        if(error!=null) {
            requester.requestFocus()
            withFrameNanos { }
            anchor.bringIntoView()
        }
    }
    OutlinedTextField(
        value, onEdit, Modifier.fillMaxWidth().focusRequester(requester).bringIntoViewRequester(anchor),
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors=OutlinedTextFieldDefaults.colors(unfocusedBorderColor=MaterialTheme.colorScheme.outline,
            focusedBorderColor=MaterialTheme.colorScheme.onSurface,focusedLabelColor=MaterialTheme.colorScheme.onSurface),
        isError = error != null,
        supportingText = if (error != null) { { Text(error) } } else null,
        visualTransformation = if (keyboard == KeyboardType.Password) {
            PasswordVisualTransformation()
        } else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard, autoCorrectEnabled = false,
            imeAction = if (next != null) ImeAction.Next else ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onNext = { next?.requestFocus() }, onDone = { save() })
    )
}
