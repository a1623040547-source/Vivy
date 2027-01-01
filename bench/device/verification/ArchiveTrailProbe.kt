package dev.vivy.archive

// Synthetic chapter IDs. The latest chapter was removed by a book update.
fun verifyReaderReturn(): Boolean {
    val old = ReadingTrail()
    old.open("first", 73)
    old.open("removed", 215)
    old.remember(36)
    val restored = ReadingTrail()
    restored.restore(old.indexTop(), old.chapters(), old.offsets()) { it == "first" }
    if (restored.chapter() != "first" || restored.top() != 215) return false
    restored.back()
    return restored.chapter() == null && restored.top() == 73
}
