package app.vivy.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import app.vivy.android.WidgetBindings.Choice
import app.vivy.android.WidgetBindings.prefs
import app.vivy.android.WidgetBindings.empty
import app.vivy.android.WidgetBindings.status
import app.vivy.android.WidgetBindings.stored
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import app.vivy.android.WidgetRoute.Target

/** Each placed instance owns one private binding. No prompt or chat title goes to the launcher. */
internal class TaskWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_LOCALE_CHANGED) return super.onReceive(context, intent)
        val manager = context.getSystemService(AppWidgetManager::class.java) ?: return
        onUpdate(context, manager, manager.getAppWidgetIds(ComponentName(context, TaskWidget::class.java)))
    }

    override fun onUpdate(c: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> render(c, stored(c,id) ?: empty(id), null) }
    }

    override fun onDeleted(c: Context, ids: IntArray) {
        ids.forEach { id ->
            prefs(c).edit().remove(id.toString()).remove("s$id").apply()
            for (edit in listOf(false,true)) tap(c,id,edit,"",PendingIntent.FLAG_NO_CREATE)?.cancel()
        }
    }

    override fun onRestored(c: Context, old: IntArray, ids: IntArray) {
        onDeleted(c,old + ids)
    }

    companion object {
        private fun placed(c:Context,id:Int) = runCatching {
            id>0 && AppWidgetManager.getInstance(c).getAppWidgetInfo(id)?.provider == ComponentName(c,TaskWidget::class.java)
        }.getOrDefault(false)

        private fun tap(c:Context,id:Int,edit:Boolean,ticket:String,flags:Int):PendingIntent? {
            val intent=Intent(c,ShellActivity::class.java).setAction(WidgetRoute.ACTION)
                .setData(Uri.parse(WidgetRoute.identity(id))).putExtra("ticket",ticket).putExtra("choose",edit)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            return PendingIntent.getActivity(c,if(edit) -id else id,intent,PendingIntent.FLAG_IMMUTABLE or flags)
        }

        private fun label(state:String,c:Context) = when(state) {
            "Running" -> c.getString(R.string.vi_widget_running)
            "Answered" -> c.getString(R.string.vi_widget_answered)
            "Completed" -> c.getString(R.string.vi_widget_finished)
            else -> taskStatusLabel(state,c,c.getString(R.string.vi_widget_view))
        }

        // Main thread only. Refresh keeps the ticket. A rebind invalidates both old actions.
        private fun render(c:Context,t:Target,status:String?) {
            val id=t.widget()
            val changed=stored(c,id)!=t
            val saved=prefs(c)
            val state=status ?: saved.getString("s$id","").orEmpty()
            if(changed || status!=null) {
                val row=JSONObject().put("thread",t.thread()).put("job",t.job()).put("seq",t.seq()).put("ticket",t.ticket())
                saved.edit().putString("$id",row.toString()).putString("s$id",if(t.seq()==0) "" else state).apply()
            }
            val views=RemoteViews(c.packageName,R.layout.vi_task_widget)
            val flags=if(changed) PendingIntent.FLAG_CANCEL_CURRENT else 0
            val choose=tap(c,id,true,t.ticket(),flags)
            val bound=t.seq()>0
            views.setTextViewText(R.id.vi_task_label,c.getString(R.string.vi_task_widget)+(if(bound)" · "+t.seq() else ""))
            views.setTextViewText(R.id.vi_task_state,if(bound)label(state,c) else c.getString(R.string.vi_task_choose))
            views.setViewVisibility(R.id.vi_task_change,if(bound)View.VISIBLE else View.GONE)
            views.setContentDescription(R.id.vi_task_change, c.getString(R.string.vi_task_choose))
            views.setOnClickPendingIntent(R.id.vi_task_change,choose)
            views.setOnClickPendingIntent(R.id.vi_task_open,if(bound)tap(c,id,false,t.ticket(),flags) else choose)
            AppWidgetManager.getInstance(c).updateAppWidget(id,views)
        }

        @JvmStatic fun valid(a:Main,t:Target) = runCatching {
            a.visible() && !a.isDestroyed && stored(a,t.widget())==t && placed(a,t.widget()) &&
                status(a.versions.db,t)!=null
        }.getOrDefault(false)

        @JvmStatic fun refresh(a:Main) {
            val c=a.applicationContext
            val saved=prefs(c)
            val targets=saved.all.keys.mapNotNull { it.toIntOrNull()?.let { id -> stored(c,id) } }.filter { it.seq()>0 }
            if(targets.isEmpty())return
            val db=a.versions.db
            // An unavailable launcher must not affect a task or its transaction.
            try {
                a.workspace.execute {
                    for(t in targets) runCatching {
                        val state=status(db,t)
                        a.runOnUiThread {
                            if(stored(c,t.widget())==t && placed(c,t.widget()) && state!=saved.getString("s"+t.widget(),"")) {
                                runCatching { render(c,if(state==null) empty(t.widget()) else t,state) }
                            }
                        }
                    }
                }
            } catch (_:java.util.concurrent.RejectedExecutionException) { /* Workspace closed. */ }
        }

        private fun resolve(a:Main,intent:Intent):Target? {
            val id=intent.data?.lastPathSegment?.toIntOrNull() ?: return null
            return WidgetRoute.resolve(stored(a,id),placed(a,id),intent.action,intent.dataString,
                intent.getStringExtra("ticket"))
        }

        @JvmStatic fun accepts(a:Main,intent:Intent) = resolve(a,intent)!=null

        @JvmStatic fun open(a:Main,intent:Intent) {
            val t=resolve(a,intent) ?: return
            if(intent.getBooleanExtra("choose",false) || t.seq()==0) {
                a.pages.open(a.getString(R.string.vi_task_choose),scroll=false) { page -> Choices(a,page,t) }
            } else a.sessions.openWidget(t)
        }

        @Composable private fun Choices(a:Main,page:AppPage,original:Target) {
            val zh=a.resources.configuration.locales[0].language=="zh"
            // Page by immutable turn insertion order, not a chat timestamp that changes during a reply.
            val cursors=remember { mutableStateListOf(Long.MAX_VALUE) }
            val before=cursors.last()
            val rows by produceState<List<Choice>?>(null,before) {
                value=null
                val start=before
                value=withContext(Dispatchers.IO) {
                    runCatching {
                        WidgetBindings.choices(a.versions.db,start,original.widget())
                    }.getOrDefault(emptyList())
                }
            }
            val list=rows
            if(list==null) { CircularProgressIndicator();return }
            if(list.isEmpty())Text(a.getString(R.string.vi_widget_empty))
            key(before) {
                LazyColumn(Modifier.fillMaxWidth()) {
                    if(cursors.size>1)item { TextButton({if(cursors.size>1)cursors.removeAt(cursors.lastIndex)}) { Text(a.getString(R.string.vi_widget_previous)) } }
                    items(list.take(40)) { item ->
                        val t=item.target
                        Column(Modifier.fillMaxWidth().clickable {
                            if(!page.isShowing || !a.visible())return@clickable
                            val state=runCatching { status(a.versions.db,t) }.getOrNull()
                            if(state==null || !placed(a,t.widget()) || stored(a,t.widget())!=original)
                                a.message(a.getString(R.string.vi_task_gone))
                            else render(a,t,state)
                            page.dismiss()
                        }.padding(vertical=14.dp)) {
                            val date = remember(item.updated,zh) {
                                val format = java.text.DateFormat.getDateTimeInstance(
                                    java.text.DateFormat.SHORT,java.text.DateFormat.SHORT,
                                    if(zh)java.util.Locale.CHINA else java.util.Locale.US)
                                format.format(java.util.Date(item.updated))
                            }
                            val title=item.title.trim()
                            val body=item.text.trim()
                            val summary=if(title.isNotEmpty() && !body.startsWith(title))title
                                else a.getString(R.string.vi_widget_updated, date)
                            Text(summary+" · "+t.seq(),style=MaterialTheme.typography.labelLarge,
                                color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(body.ifEmpty { title },style=MaterialTheme.typography.bodyLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                        HorizontalDivider()
                    }
                    if(list.size>40)item { TextButton({if(before==cursors.last())cursors.add(list[39].row)}) { Text(a.getString(R.string.vi_widget_next)) } }
                }
            }
        }
    }
}
