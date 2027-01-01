package app.vivy.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal class ImageStudio : ImageActions(), ConnectionOptions {
    // Window memory only. Configuration changes retain edits, process death never restores them.
    private data class Draft(val revision:String,val route:String,val model:String)
    private class Edits : ViewModel() { var draft: Draft? = null }
    @Composable override fun Options(zh: Boolean, enabled: Boolean, load: () -> org.json.JSONObject, save: (String,String) -> Unit) {
        var routes by remember { mutableStateOf<JSONObject?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try { routes=withContext(Dispatchers.IO){load()} }
            catch(_:Exception){failed=true}
        }
        val data=routes
        val colors=MaterialTheme.colorScheme
        Text(if(zh)"图像生成" else "Image generation",modifier=Modifier.padding(top=4.dp,bottom=6.dp),fontWeight=FontWeight.Medium,fontSize=15.sp)
        if(data==null){
            if(failed) Text(if(zh)"无法读取连接" else "Couldn’t load connections",color=colors.error)
            else LinearProgressIndicator()
            return
        }
        val rows=data.getJSONArray("choices")
        val initial=data.optString("selected")
        if(rows.length()==0 && initial.isEmpty()){
            Text(if(zh)"未保存兼容的自定义连接。" else "No compatible custom connection saved.",color=colors.onSurfaceVariant,fontSize=14.sp)
            return
        }
        val revision=data.optString("revision")
        val owner = checkNotNull(LocalView.current.findViewTreeViewModelStoreOwner())
        val edits = remember(owner) {
            val factory = viewModelFactory { initializer { Edits() } }
            ViewModelProvider(owner, factory)[Edits::class.java]
        }
        val pending=remember(data, edits){
            edits.draft?.takeIf { d -> revision.isNotEmpty() && revision==d.revision &&
                (d.route.isEmpty() || (0 until rows.length()).any { rows.getJSONObject(it).optString("id")==d.route }) }
        }
        var selected by remember(data){mutableStateOf(pending?.route ?: initial)}
        var model by remember(data){mutableStateOf(pending?.model ?: data.optString("model"))}
        val dirty=selected!=initial || model.trim()!=data.optString("model")
        SideEffect { edits.draft=if(dirty) Draft(revision,selected,model) else null }
        for(i in -1 until rows.length()){
            val entry=rows.optJSONObject(i)
            val id=entry?.optString("id").orEmpty()
            val title=if(entry==null) {if(zh)"关闭" else "Off"} else (if(zh)"使用 " else "Use ")+entry.optString("label")
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(selected==id,enabled=enabled,role=Role.RadioButton){
                if(id!=selected){
                    selected=id
                    model=if(id==initial)data.optString("model") else entry?.optString("model").orEmpty()
                }
            }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                RadioButton(selected==id,null,enabled=enabled,colors=RadioButtonDefaults.colors(selectedColor=colors.onSurface))
                Text(title,Modifier.weight(1f))
            }
        }
        val valid=selected.isEmpty() || modelId.matches(model.trim())
        if(selected.isNotEmpty()) {
            OutlinedTextField(model,{model=it},singleLine=true,enabled=enabled,modifier=Modifier.fillMaxWidth(),
                label={Text(if(zh)"图像模型" else "Image model")},isError=!valid,
                supportingText={Text(if(!valid) {
                    if(zh)"请输入有效的模型 ID" else "Enter a valid model ID."
                } else if(zh)"图像请求将发送给所选服务。请确认该服务支持此模型，调用可能收费。"
                  else "Image prompts go to this provider. Check model support and pricing first.")})
        }
        if(dirty) {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Button(onClick={
                val route=selected
                val name=model.trim()
                save(route,name)
            },modifier=Modifier.padding(bottom=10.dp),enabled=enabled&&valid){Text(if(zh)"保存默认设置" else "Save default")}
            TextButton(onClick={selected=initial;model=data.optString("model")},enabled=enabled){
                Text(if(zh)"撤销" else "Discard")
            }
            }
        }
    }
}
