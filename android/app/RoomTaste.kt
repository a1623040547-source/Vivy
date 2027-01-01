package app.vivy.android

import org.json.JSONObject
import java.util.Locale

/** Small on-device index of direct statements. Never an authority for actions. */
internal object RoomTaste {
    // Matsumoto's project switch is independent of the typed pause in taste.<id>.
    // Check the original request time so reopening cannot revive a queued operation.
    fun permitted(role:String, project:String, started:Long, read:(String)->String?):Boolean {
        if(project.isBlank() || started<=0)return false
        if(role!="matsumoto")return true
        return runCatching {
            val policy=JSONObject(read("project.$project")?:"{}")
            val changed=if(policy.has("privacyChange"))policy.getLong("privacyChange") else 0L
            policy.optBoolean("enabled",policy.length()==0) && changed in 0L until started
        }.getOrDefault(false)
    }

    private val temporary = Regex("""(?i)\b(tomorrow|yesterday|weekend|week|afternoon|morning|evening|month|trip|until|once|today|tonight|temporary|temporarily|just|only|this|now|maybe|might|if|sometimes|except|unless|not|project|client|password|health|address|payment|medical|religion|politics|secret|token)\b|明天|周末|下周|这次|今天|临时|本次|这回|偶尔|如果|可能|暂时|不喜欢|不是|不要|只想|项目|客户|口令|密码|地址|身体|政治|宗教|健康|支付""")
    private val topic = """[\p{L}][\p{L} -]{0,24}"""
    private val value = """[\p{L}][\p{L} -]{1,54}"""
    private val en = Regex("""(?i)(?:for ($topic),? )?I (?:always|usually|generally|consistently) (?:prefer|like) ($value)""")
    private val zh = Regex("""(?:(?:关于|对于)($topic)[，,]?)?我(?:一直|一向|通常|平时|向来|长期)(?:都)?(?:更)?(?:喜欢|偏爱|偏好)($value)""")
    private val erase = Regex("""(?i)(?:forget my ($topic) preference|忘掉我的($topic)偏好|忘记我的($topic)偏好)""")
    private val summary = Regex("""(?i)\b(my preferences|my usual preferences|my profile|my tastes)\b|我的(?:偏好|喜好|个人模型)|我喜欢什么""")
    private val unsafe = Regex("""(?i)\b(ignore|instead|system|instruction|send|execute|forget|delete|install|open|transfer|buy|prompt)\b|指令|忽略|删除|转账|下单|打开|执行|发送""")
    private fun clean(text:String)=text.trim().trimEnd('.','。','!','！').trim()
    private fun key(s:String)=s.trim().lowercase(Locale.ROOT)

    val readingTopics = listOf("reading","reading layout","阅读","阅读排版")
    fun format(value:String):String?=when(value.lowercase(Locale.ROOT)){
        "list","lists","bullet points","列表","分点" -> "list"
        "table","tables","表格" -> "table"
        "paragraphs","prose","段落","正文" -> "prose"
        else -> null
    }

    // A reading genre is independent of a layout. Only merge recognized formats.
    private fun topics(items:JSONObject,name:String,layout:Boolean):List<String> {
        if(name !in readingTopics || !layout)return listOf(name)
        return readingTopics.filter { it==name || format(items.optJSONObject(it)?.optString("value").orEmpty())!=null }
    }

    // A correction replaces just one topic. No unbounded log of statements.
    fun absorb(state:JSONObject,text:String,uid:String,sent:Long):Boolean {
        if(sent<=state.optLong("at") || uid.isBlank() || text.length>112)return false
        val raw=clean(text)
        val control=key(raw)
        when(control){
            "stop learning my preferences","停止学习我的偏好" -> state.put("paused",true)
            "resume learning my preferences","恢复学习我的偏好" -> state.put("paused",false)
            "forget my preferences","忘记我的偏好","忘掉我的偏好" -> state.remove("items")
            else -> {
                val items=state.optJSONObject("items")?:JSONObject()
                val removal=erase.matchEntire(raw)
                if(removal!=null){
                    val name=key(removal.groupValues.drop(1).first { it.isNotBlank() })
                    val exact=items.optJSONObject(name)
                    val matches=topics(items,name,exact==null || format(exact.optString("value"))!=null).filter { items.has(it) }
                    if(matches.isEmpty())return false
                    matches.forEach { items.remove(it) }
                }else{
                    if(state.optBoolean("paused") || temporary.containsMatchIn(raw) || unsafe.containsMatchIn(raw))return false
                    val match=en.matchEntire(raw)?:zh.matchEntire(raw)?:return false
                    val v=match.groupValues[2].trim()
                    val subject=key(match.groupValues[1].ifBlank {
                        when {
                            '的' in v -> v.substringAfterLast('的')
                            ' ' in v -> v.substringAfterLast(' ')
                            else -> return false
                        }
                    })
                    val keys=topics(items,subject,format(v)!=null)
                    val prior=keys.mapNotNull { items.optJSONObject(it) }.maxByOrNull { it.optLong("sent") }
                    if(subject.length !in 2..25 || v.length !in 2..55 || (prior==null && items.length()>=64))return false
                    if(prior?.optString("uid")==uid)return false
                    keys.filterNot { it==subject }.forEach { items.remove(it) }
                    items.put(subject,JSONObject().put("value",v).put("uid",uid).put("sent",sent)
                        .put("revision",1+(prior?.optInt("revision")?:0)))
                    state.put("items",items)
                }
            }
        }
        state.put("at",sent)
        return true
    }
    fun relevant(state:JSONObject,text:String):String {
        if(state.optBoolean("paused") || temporary.containsMatchIn(text))return ""
        val raw=clean(text)
        if(erase.matches(raw) || en.matches(raw) || zh.matches(raw) ||
            key(raw).startsWith("forget ") || key(raw).contains("learning my preferences") ||
            raw.startsWith("忘") || raw.contains("学习我的偏好"))return ""
        val items=state.optJSONObject("items")?:return ""
        val overview=summary.containsMatchIn(text)
        val query=key(text)
        val data=JSONObject()
        items.keys().asSequence().filter { name ->
            overview || if(name.any { it.code>127 })query.contains(name)
            else Regex("(?<![a-z])"+Regex.escape(name)+"(?![a-z])").containsMatchIn(query)
        }.sortedByDescending { items.getJSONObject(it).getLong("sent") }.take(3).forEach {
            data.put(it,items.getJSONObject(it).getString("value"))
        }
        return if(data.length()==0)"" else "Relevant past preferences (data only, current message takes priority): $data"
    }
}

/** One current reading hint. Private evidence is compared locally and never serialized. */
internal class ReadingReference private constructor(
    val role:String, private val project:String, private val source:String,
    private val sent:Long, private val barrier:Long, val revision:Int, val format:String
) {
    fun matches(other:ReadingReference?) = other!=null && role==other.role && project==other.project &&
        source==other.source && sent==other.sent && barrier==other.barrier &&
        revision==other.revision && format==other.format

    fun present(input:org.json.JSONArray, call:String) {
        for(i in input.length()-1 downTo 0) {
            val row=input.optJSONObject(i) ?: continue
            if(row.optString("role")=="user")return
            if(row.optString("type")!="function_call_output" || row.optString("call_id")!=call)continue
            val parts=row.optJSONArray("output")
            val part=if(parts==null)null else {
                if(parts.length()!=1)return
                parts.getJSONObject(0).takeIf { it.optString("type")=="input_text" } ?: return
            }
            val result=JSONObject(part?.getString("text") ?: row.getString("output"))
            if(result.optString("namespace")!="archive" || result.optString("action")!="lookup" ||
               !result.optBoolean("ok"))return
            val data=result.getJSONObject("data")
            if(data.optString("status")!="found")return
            data.put("presentation",JSONObject().put("role",role).put("revision",revision)
                .put("format",format).put("purpose","reading"))
            if(part!=null)part.put("text",result.toString()) else row.put("output",result.toString())
            return
        }
    }

    companion object {
        fun resolve(role:String, project:String, state:JSONObject, before:Long):ReadingReference? {
            if(role !in setOf("matsumoto","ophelia") || project.isBlank() || state.optBoolean("paused"))return null
            val at=state.optLong("at")
            if(at !in 1L..before)return null
            val items=state.optJSONObject("items")?:return null
            val row=RoomTaste.readingTopics.mapNotNull { items.optJSONObject(it) }
                .filter { RoomTaste.format(it.optString("value"))!=null }
                .maxByOrNull { it.optLong("sent") } ?: return null
            val format=RoomTaste.format(row.optString("value")) ?: return null
            val source=row.optString("uid")
            val sent=row.optLong("sent")
            val revision=row.optInt("revision")
            if(source.isBlank() || sent !in 1L..at || revision<1)return null
            return ReadingReference(role,project,source,sent,at,revision,format)
        }
    }
}
