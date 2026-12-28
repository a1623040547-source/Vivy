package app.vivy.android

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable fun WebConnectionCheck(input:JSONObject){
    val app=LocalContext.current.applicationContext
    var status by remember { mutableStateOf("binding") }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(app){
        val job=java.util.UUID.randomUUID().toString()
        fun command(action:String)=JSONObject().put("action",action).put("job",job)
        WebClient.send(app,command("tabs")){data,_->
            if(data.optJSONArray("tabs")?.length()!=0)status="tabs failed"
            else if(!input.optBoolean("open"))status="tabs OK"
            else WebClient.send(app,command("open").put("url","https://m.taobao.com/")){opened,_->
                val id=opened.optString("tab")
                if(id.isBlank())status="open failed"
                else WebClient.send(app,command("close").put("tab",id)){closed,_->
                    status=if(closed.optInt("count",-1)==0)"tabs open close OK" else "close failed"
                }
            }
        }
        while(status=="binding" && tick<45){delay(30);tick++}
    }
    Text("$status $tick")
}
