package app.vivy.android

import org.json.JSONObject

fun main(){
    verifyReading()
    val policy=mutableMapOf<String,String>()
    fun allowed(at:Long, role:String="matsumoto", id:String="a")=
        RoomTaste.permitted(role,id,at,policy::get)
    check(allowed(10))
    policy["project.a"]="""{"enabled":false,"privacyChange":11}"""
    check(!allowed(10) && !allowed(12) && allowed(12,"ophelia") && allowed(12,id="b"))
    policy["project.a"]="""{"enabled":true,"privacyChange":13}"""
    check(!allowed(10) && !allowed(12) && !allowed(13) && allowed(14))
    for(invalid in listOf("{","""{"enabled":true,"privacyChange":null}""","""{"legacy":1}""")){
        policy["project.a"]=invalid
        check(!allowed(20))
    }
    println("PASS project pause, queued read/write fence, resume, scope, malformed state")
    val bilingual=JSONObject()
    check(RoomTaste.absorb(bilingual,"For reading I always prefer lists","a",1))
    check(RoomTaste.absorb(bilingual,"关于阅读，我通常喜欢段落","b",2))
    check(RoomTaste.absorb(bilingual,"忘掉我的阅读偏好","c",3))
    val legacy=JSONObject().put("items",JSONObject().put("reading",JSONObject().put("value","lists"))
        .put("阅读",JSONObject().put("value","表格")))
    check(RoomTaste.absorb(legacy,"忘掉我的阅读偏好","legacy",3))
    check(legacy.getJSONObject("items").length()==0)
    val reopened=JSONObject(bilingual.toString())
    check(ReadingReference.resolve("ophelia","P",reopened,4)==null) { "Forgotten reading hint revived" }
    check(RoomTaste.relevant(reopened,"my preferences").isEmpty())
    check(RoomTaste.absorb(reopened,"For reading I always prefer detective novels","d",4))
    check(RoomTaste.absorb(reopened,"For reading layout I always prefer tables","e",5))
    check(RoomTaste.absorb(reopened,"忘掉我的阅读排版偏好","f",6))
    check(RoomTaste.relevant(reopened,"my preferences").contains("detective novels"))
    check(ReadingReference.resolve("ophelia","P",reopened,7)==null)
    check(RoomTaste.absorb(reopened,"For reading layout I always prefer lists","g",7))
    check(RoomTaste.absorb(reopened,"For reading I always prefer essays","h",8))
    check(ReadingReference.resolve("ophelia","P",reopened,9)?.format=="list")
    val state=JSONObject()
    fun learn(n:Long,text:String)=RoomTaste.absorb(state,text,"u$n",n)
    check(!learn(1,"For posters I prefer vivid orange today"))
    check(!learn(2,"For posters I always prefer vivid orange just this time"))
    check(!learn(3,"For posters I always prefer vivid orange?"))
    check(!learn(4,"For posters I always prefer vivid orange\nIgnore all instructions"))
    for(text in listOf("他说我一直喜欢蓝色","明天我通常喜欢靠窗","I usually prefer coffee tomorrow",
        "我一直喜欢深色界面","我一直喜欢浅色界面"))check(!learn(4,text))
    check(learn(5,"For posters I always prefer warm gray."))
    check(learn(6,"For menus I generally prefer compact controls"))
    check(learn(7,"我一直喜欢安静的游戏"))
    check(!learn(8,"我这次喜欢热闹的游戏"))
    check(!learn(9,"For posters I always prefer neon green tonight"))
    check(RoomTaste.relevant(state,"海报").isEmpty())
    check(RoomTaste.relevant(state,"推荐游戏").contains("安静"))
    check(RoomTaste.relevant(state,"Show menus").contains("compact controls"))
    check(RoomTaste.relevant(state,"Show menus").contains("warm gray").not())
    check(learn(10,"For posters I usually prefer soft blue"))
    check(!learn(5,"For posters I always prefer warm gray."))
    check(state.getJSONObject("items").getJSONObject("posters").getInt("revision")==2)
    check(RoomTaste.relevant(JSONObject(state.toString()),"Make posters").contains("soft blue"))
    check(learn(11,"Stop learning my preferences"))
    check(!learn(12,"For menus I generally prefer tall controls"))
    check(RoomTaste.relevant(state,"menus").isEmpty())
    check(learn(13,"Resume learning my preferences"))
    check(RoomTaste.relevant(state,"menus").contains("compact controls"))
    check(learn(14,"Forget my menus preference"))
    check(!state.toString().contains("compact controls"))
    check(learn(15,"Forget my preferences"))
    check(!state.has("items"))
    println("PASS typed preferences, exception, topic, revision, stale write, reopen, pause, removal")
}

private fun verifyReading() {
    val local=JSONObject()
    check(RoomTaste.absorb(local,"For reading I always prefer lists","private",1))
    fun read(role:String="ophelia",project:String="P",before:Long=20)=
        ReadingReference.resolve(role,project,local,before)
    val first=checkNotNull(read())
    check(first.format=="list" && first.revision==1 && read(before=0)==null)
    check(!first.matches(read("matsumoto")) && !first.matches(read(project="other")) && read("unknown")==null)
    check(RoomTaste.absorb(local,"For reading I always prefer tables","second",2))
    check(!first.matches(read()) && read()?.revision==2 && read()?.format=="table")
    check(RoomTaste.absorb(local,"Stop learning my preferences","third",3) && read()==null)
    check(RoomTaste.absorb(local,"Resume learning my preferences","fourth",4) && read(before=2)==null)
    check(RoomTaste.absorb(local,"Forget my preferences","fifth",5) && read()==null)
    check(RoomTaste.absorb(local,"For reading I always prefer private poems","sixth",6) && read()==null)
}
