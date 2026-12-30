package app.vivy.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import app.vivy.android.WidgetRoute.Target
import org.json.JSONObject

internal object WidgetBindings {
    fun prefs(c: Context) = c.getSharedPreferences("task-widget-v1",Context.MODE_PRIVATE)
    fun empty(id:Int) = Target(id,"","",0,WidgetRoute.fresh())
    fun stored(c: Context, id: Int):Target? = runCatching {
        val row=JSONObject(prefs(c).getString(id.toString(),null) ?: return null)
        Target(id,row.getString("thread"),row.getString("job"),row.getInt("seq"),row.getString("ticket"))
    }.getOrNull()

    fun status(db:SQLiteDatabase,t:Target):String? {
        val prior=db.rawQuery(WidgetRoute.LOOKUP,arrayOf(t.thread(),t.seq().toString(),t.job())).use {
            if(!it.moveToFirst())return null
            it.getString(0)
        }
        // A resumed task can be running while its preceding result remains in turn_runs.
        // A startJob alone does not prove that its task is still running.
        db.rawQuery("SELECT CASE WHEN (SELECT v FROM kv WHERE k='context.id')=? THEN "+
            "(SELECT v FROM kv WHERE k='task') ELSE (SELECT v FROM chat_state WHERE thread=? AND k='task') END",
            arrayOf(t.thread(),t.thread())).use {
            if(!it.moveToFirst() || it.isNull(0))return prior
            val task=JSONObject(it.getString(0))
            return task.optString("status").takeIf { _ -> task.optString("taskId")==t.job() &&
                task.optString("thread")==t.thread() && TurnStore.seq(task)==t.seq() } ?: prior
        }
    }

    class Choice(val target:Target,val title:String,val text:String,val updated:Long,val row:Long)


    fun choices(db:SQLiteDatabase,start:Long,id:Int):List<Choice> =
        db.rawQuery(WidgetRoute.LIST,arrayOf(start.toString())).use { cursor ->
            buildList {
                while(cursor.moveToNext()) {
                    val t=Target(id,cursor.getString(0),cursor.getString(1),
                        cursor.getInt(2),WidgetRoute.fresh())
                    add(Choice(t,cursor.getString(3),cursor.getString(4),cursor.getLong(5),cursor.getLong(6)))
                }
            }
        }
}
