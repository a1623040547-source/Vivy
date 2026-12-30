package app.vivy.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import android.widget.RemoteViews
import org.json.JSONObject

/** Host availability is distinct from a user placing a widget or associating a peer. */
internal object AndroidSurfaces {
    internal fun widgetState(supported: Boolean, hasService: Boolean, instances: Int) = when {
        !supported -> "unsupported"
        !hasService -> "unavailable"
        instances == 0 -> "not_placed"
        else -> "available"
    }

    @JvmStatic
    fun call(context: Context, name: String, @Suppress("UNUSED_PARAMETER") args: JSONObject): JSONObject? {
        val refresh = when (name) {
            "android.surfaces.status" -> false
            "android.surfaces.refresh" -> true
            else -> return null
        }
        return try {
            val manager = context.getSystemService(AppWidgetManager::class.java)
            val pm = context.packageManager
            val supported = pm.hasSystemFeature(PackageManager.FEATURE_APP_WIDGETS)
            val ids = if (supported && manager != null)
                manager.getAppWidgetIds(ComponentName(context, SpaceWidget::class.java))
            else intArrayOf()
            val tasks = if (supported && manager != null)
                manager.getAppWidgetIds(ComponentName(context, TaskWidget::class.java)).size else 0
            val state = widgetState(supported, manager != null, ids.size)
            if (refresh && ids.isNotEmpty()) SpaceWidget.update(context, requireNotNull(manager), ids)
            val status = when {
                !refresh || ids.isNotEmpty() -> "available"
                !supported -> "unsupported"
                else -> "unavailable"
            }
            val tile = ComponentName(context, VivyTile::class.java)
            val registered = runCatching { pm.getServiceInfo(tile, 0).enabled }.getOrDefault(false)
            JSONObject().put("status", status).put("api", Build.VERSION.SDK_INT)
                .put("homeWidget", state).put("instances", ids.size)
                .put("taskWidget",widgetState(supported, manager != null, tasks)).put("taskInstances",tasks)
                .put("quickSettings", if (registered) "tile_registered" else "tile_not_registered")
                .put("tilePlacement", "unknown")
                .put("lockScreen", "no_private_content_or_lock_screen_widget")
                .put("companionSetupSupported", pm.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP))
                .put("crossDevice", "foreground_wifi_on_request")
                .put("peerReview", "environment_devices").put("agentCanSend", false)
                .put("peerDraft", "wifi_or_manual_share_and_paste").put("pairedTransport", false)
                .apply { if (refresh) put("updatesSubmitted", ids.size) }
        } catch (e: RuntimeException) {
            JSONObject().put("status", "error").put("reason", e.javaClass.simpleName)
        }
    }
}

/** A manual snapshot of the volume used for local builds. No periodic work or chat access. */
class SpaceWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == REFRESH || intent.action == Intent.ACTION_LOCALE_CHANGED) {
            AndroidSurfaces.call(context, "android.surfaces.refresh", JSONObject())
        } else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        update(context, manager, ids)
    }

    internal companion object {
        private const val REFRESH = "app.vivy.action.REFRESH_SPACE"

        fun update(context: Context, manager: AppWidgetManager, ids: IntArray) {
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.vi_space_widget)
            views.setContentDescription(R.id.vi_space_refresh, context.getString(R.string.vi_space_refresh))
            val free = Formatter.formatShortFileSize(context, context.filesDir.usableSpace)
            views.setTextViewText(R.id.vi_space_value, context.getString(R.string.vi_space_free, free))
            val open = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
            views.setOnClickPendingIntent(R.id.vi_space_open,
                PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
            views.setOnClickPendingIntent(R.id.vi_space_refresh,
                PendingIntent.getBroadcast(context, 0, Intent(context, SpaceWidget::class.java).setAction(REFRESH),
                    PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(ids, views)
        }
    }
}
