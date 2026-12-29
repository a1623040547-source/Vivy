package app.vivy.android

// kotlinc android/app/SidebarOrder.kt bench/SidebarOrderTest.kt -include-runtime -d /tmp/sidebar.jar
// java -jar /tmp/sidebar.jar
fun main() {
    val available = setOf("core","room","child","web","device:tool:component@signer:20")
    with(SidebarOrder) {
        check(clean(emptyList(), available).isEmpty())
        val pinned = toggle(toggle(toggle(emptyList(),"child"),"room"),"web")
        check(pinned == listOf("child","room","web"))
        check(toggle(pinned,"core") == pinned)
        check(toggle(pinned,"room") == listOf("child","web"))
        val reordered = move(pinned,"web",0)
        check(reordered == listOf("web","child","room"))
        check(move(reordered,"web",2) == pinned)
        check(move(pinned,"web",3) == pinned && move(pinned,"child",-1) == pinned)
        check(clean((reordered+reordered).joinToString("\n").lines(),available) == reordered)
        check(clean(reordered,available-"room") == listOf("web","child"))
        check(clean(listOf("device:tool:component@signer:19","device:tool:component@other:20"),available).isEmpty())
    }
    println("PASS sidebar order, limit, duplicates, removal, reinstall and signer change")
}
