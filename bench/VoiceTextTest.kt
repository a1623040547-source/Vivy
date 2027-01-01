package app.vivy.android

fun main() {
    val cases = listOf(
        Triple("", "Hello!", "Hello!"),
        Triple("Keep the", "title", "Keep the title"),
        Triple("Line one\n", "Line two", "Line one\nLine two"),
        Triple("保留", "原来的标题", "保留原来的标题"),
        Triple("Keep ", "both", "Keep both"),
        Triple("一共", "12 people", "一共12 people"),
        Triple("Notes", "", "Notes"),
        Triple("Hello", ", world", "Hello, world")
    )
    for ((draft, speech, expected) in cases) check(VoiceText.append(draft, speech) == expected)
    println("Voice draft append checks: " + cases.size)
}
