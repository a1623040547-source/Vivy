package app.vivy.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

import java.security.MessageDigest
import java.util.UUID
import kotlin.concurrent.thread

internal class ImageStudio:ImageActions(),SkillPages {
    override val routes=setOf("gallery")
    @Composable override fun Page(host:Main,route:String,zh:Boolean,hasDraft:Boolean,startChat:()->Unit,open:(String)->Unit) {
        fun t(en:String,cn:String)=if(zh)cn else en
        val owner=host.thread
        val path=skillTarget(host)?.optString("path")?:return
        var saved by remember{mutableStateOf(model(host))}
        var choice by remember{mutableStateOf(saved)}
        val recent by produceState<List<String>>(emptyList(),owner,path){
            value=withContext(Dispatchers.IO){runCatching {
                recent(host,owner,path)
            }.getOrDefault(emptyList())}
        }
        SkillTitle(t("From words to artwork","把想法变成画面"))
        Text(t("Your current connection must support OpenAI Images and PNG output. Each request may cost extra.","当前连接需支持 OpenAI Images 和 PNG 输出。每次生成可能单独计费。"))
        OutlinedTextField(choice,{choice=it},label={Text(t("Image model","生图模型"))},singleLine=true,modifier=Modifier.fillMaxWidth())
        if(choice!=saved)TextButton({preferences(host).edit().putString("model",choice).apply();saved=choice},enabled=modelId.matches(choice)){Text(t("Save model","保存模型"))}
        ChatAction(zh,hasDraft,t("Describe your image","描述想要的画面"),Color(0xff7334b8),startChat)
        if(recent.isNotEmpty())Text(t("Recent in this chat","本会话最近生成"),style=MaterialTheme.typography.titleMedium)
        recent.forEach{file->
            val picture by produceState<Pair<Bitmap,JSONObject>?>(null,file){
                value=withContext(Dispatchers.IO){runCatching {
                    picture(host,owner,path,file)
                }.getOrNull()}
            }
            picture?.let{(bmp,meta)->
                Image(bmp.asImageBitmap(),file,Modifier.fillMaxWidth().heightIn(max=300.dp))
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text("${meta.getString("model")} · ${meta.getInt("width")} × ${meta.getInt("height")} px\n${file}",style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
