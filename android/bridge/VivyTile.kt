package app.vivy.android

import android.app.PendingIntent
import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.content.Context
import android.text.format.Formatter
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

private fun Context.spaceAction() = getSharedPreferences("quick_settings", Context.MODE_PRIVATE)
    .getBoolean("show_space", false)

/** Long-press preferences are opened only by System UI. Ignore incoming data. */
class TilePreferences : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val actions = arrayOf(getString(R.string.vi_tile_open), getString(R.string.vi_space_label))
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.vi_tile_action)
            .setSingleChoiceItems(actions, if (spaceAction()) 1 else 0) { _, which ->
                getSharedPreferences("quick_settings", MODE_PRIVATE).edit()
                    .putBoolean("show_space", which == 1).apply()
                finish()
            }
            .setOnCancelListener { finish() }
            .show()
    }
}

/** A user-placed shortcut. No chat content or work is exposed on the lock screen. */
class VivyTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.vi_name)
            val action = getString(if (spaceAction()) R.string.vi_space_label else R.string.vi_tile_open)
            if (Build.VERSION.SDK_INT >= 29) subtitle = action
            contentDescription = "$label, $action"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { performAction() } else performAction()
    }

    private fun performAction() {
        if (isLocked) return
        if (!spaceAction()) return openVivy()
        val bytes = filesDir.usableSpace
        val result = if (bytes > 0) getString(R.string.vi_space_free, Formatter.formatShortFileSize(this, bytes))
            else getString(R.string.vi_tile_unavailable)
        showDialog(AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.vi_space_label)
            .setMessage(result)
            .setPositiveButton(android.R.string.ok, null)
            .create())
    }

    @Suppress("DEPRECATION")
    private fun openVivy() {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE))
        } else startActivityAndCollapse(launch)
    }
}
