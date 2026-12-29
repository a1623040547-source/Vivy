package app.vivy.android

fun main() {
    check(AndroidLocal.fresh(0) && AndroidLocal.fresh(30_000))
    check(!AndroidLocal.fresh(-1) && !AndroidLocal.fresh(30_001))
    check(AndroidLocal.webLink("https", "example.org", null))
    check(!AndroidLocal.webLink("intent", "example.org", null))
    check(!AndroidLocal.webLink("https", "", null))
    check(!AndroidLocal.webLink("https", "example.org", "user"))
}
