package app.vivy.android

fun main() {
    check(AndroidLocal.fresh(0) && AndroidLocal.fresh(30_000))
    check(!AndroidLocal.fresh(-1) && !AndroidLocal.fresh(30_001))
    check(AndroidLocal.usable(30_000, 1_500f))
    check(!AndroidLocal.usable(30_001, 1f))
    check(!AndroidLocal.usable(0, Float.NaN))
    check(!AndroidLocal.usable(0, -1f))
    check(AndroidLocal.waitMs(-1)==500L)
    check(AndroidLocal.waitMs(15_000)==15_000L)
    check(AndroidLocal.waitMs(Long.MAX_VALUE)==30_000L)
    check(!AndroidLocal.refreshDue(0,749,15_000))
    check(AndroidLocal.refreshDue(0,750,15_000))
    check(!AndroidLocal.refreshDue(1,2999,15_000))
    check(AndroidLocal.refreshDue(1,3000,15_000))
    check(!AndroidLocal.refreshDue(2,14999,15_000))
    check(!AndroidLocal.refreshDue(0,750,500))
    check(!AndroidLocal.refreshDue(1,3000,3000))
    check(AndroidLocal.webLink("https", "example.org", null))
    check(!AndroidLocal.webLink("intent", "example.org", null))
    check(!AndroidLocal.webLink("https", "", null))
    check(!AndroidLocal.webLink("https", "example.org", "user"))
}
