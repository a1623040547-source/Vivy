package app.vivy.android

import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class SidebarPins {
    var ids by mutableStateOf<List<String>?>(null)
        private set
    private lateinit var prefs: android.content.SharedPreferences

    suspend fun load(host: Main) {
        if (ids != null) return
        val (store, saved) = withContext(Dispatchers.IO) {
            val p = host.getSharedPreferences("sidebar", 0)
            p to p.getString("order", "").orEmpty().lines().filter(String::isNotBlank)
        }
        if (ids == null) { prefs = store; ids = saved.distinct().take(SidebarOrder.limit) }
    }

    fun save(next: List<String>) {
        if (ids == null || next == ids) return
        require(next.size <= SidebarOrder.limit && next.distinct() == next)
        prefs.edit().putString("order", next.joinToString("\n")).apply()
        ids = next
    }
}
