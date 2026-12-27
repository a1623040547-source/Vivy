package app.vivy.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal class ImageStudio : ImageActions(), ConnectionOptions {
    @Composable override fun Options(host: Main, zh: Boolean, saved: String, enabled: Boolean, save: (String) -> Unit) {
        val current=saved.ifBlank { preferences(host).getString("model",null)?:"gpt-image-1" }
        var choice by remember(current) { mutableStateOf(current) }
        var editing by remember { mutableStateOf(false) }
        val colors=MaterialTheme.colorScheme
        val title=if(zh)"生图模型" else "Image model"
        if(!editing) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable(enabled=enabled,role=Role.Button){editing=true}
                .heightIn(min=50.dp).padding(vertical=6.dp),
                horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                Glyph("photo",colors.onSurface,Modifier.size(20.dp))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Text(title,fontSize=16.sp,fontWeight=FontWeight.Medium,lineHeight=21.sp)
                    Text(current,color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=19.sp)
                }
                Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).rotate(-90f))
            }
            return
        }
        val valid=modelId.matches(choice.trim())
        OutlinedTextField(choice,{choice=it},singleLine=true,enabled=enabled,modifier=Modifier.fillMaxWidth(),
            label={Text(title)},isError=!valid,
            supportingText={Text(if(!valid) {
                if(zh)"请使用 1–120 个英文字母、数字或 . _ : / -" else "Use 1–120 letters, numbers or . _ : / -"
            } else if(zh)"使用这条连接的密钥和同源服务，可能产生费用。"
              else "Uses this connection’s key and origin. Charges may apply.")})
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
            TextButton({choice=current;editing=false},enabled=enabled){Text(if(zh)"取消" else "Cancel")}
            TextButton({save(choice.trim())},enabled=enabled&&valid){Text(if(zh)"保存" else "Save")}
        }
    }
}
