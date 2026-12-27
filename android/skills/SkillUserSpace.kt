package app.vivy.android

import android.content.Context
import android.content.SharedPreferences

/** App-private state, never part of the source tree. Native modules share an Android UID. */
class SkillUserSpace(context: Context, private val id: String) {
    init { require(id.matches(Regex("[a-z][a-z0-9_]{0,30}"))) }
    private val app = context.applicationContext
    val config: SharedPreferences by lazy { app.getSharedPreferences("user.$id.config", 0) }
    val data: SharedPreferences by lazy { app.getSharedPreferences("user.$id.data", 0) }

    @Synchronized fun migrateLegacy(settings: Set<String>): Boolean {
        if (data.getBoolean("_migrated", false)) return true
        val legacy = app.getSharedPreferences("skill.$id", 0).all
        val preferences = config.edit()
        val values = data.edit()
        for ((key, value) in legacy) {
            val target = if (key in settings) config else data
            if (target.contains(key)) continue
            val editor = if (key in settings) preferences else values
            when (value) {
                is Int -> editor.putInt(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is String -> editor.putString(key, value)
                is Float -> editor.putFloat(key, value)
                is Long -> editor.putLong(key, value)
                else -> return false
            }
        }
        return preferences.commit() && values.commit() && data.edit().putBoolean("_migrated", true).commit()
    }
}
