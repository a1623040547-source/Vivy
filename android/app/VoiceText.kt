package app.vivy.android

internal object VoiceText {
    fun append(draft: String, spoken: String): String {
        val last = draft.lastOrNull() ?: return spoken
        val first = spoken.firstOrNull() ?: return draft
        val space = !last.isWhitespace() && first.isLetterOrDigit() &&
            last.code < 0x3000 && first.code < 0x3000
        return if (space) "$draft $spoken" else draft + spoken
    }
}
