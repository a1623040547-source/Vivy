package app.vivy.android

internal object SidebarOrder {
    const val limit = 3
    fun clean(ids: List<String>, available: Set<String>) =
        ids.filter { it in available }.distinct().take(limit)
    fun move(ids: List<String>, id: String, position: Int): List<String> {
        if (id !in ids || position !in ids.indices) return ids
        return ids.toMutableList().apply { remove(id); add(position, id) }
    }
    fun toggle(ids: List<String>, id: String) = when {
        id in ids -> ids - id
        ids.size >= limit -> ids
        else -> ids + id
    }
}
