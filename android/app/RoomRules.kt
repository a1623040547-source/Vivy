package app.vivy.android

/** Local literal evidence only. Neither a business policy nor permission to transmit it. */
internal class RoomRules(val version:String,private val body:String,private val current:()->Boolean) {
    fun containsClause(clause:String):Boolean {
        if(!current() || body.length !in 1..96000 || clause.length !in 12..240 ||
            clause.any { it.isISOControl() })return false
        // Do not infer a positive statement from a substring inside a prohibition.
        val found=body.lineSequence().any { line ->
            val text=line.trim().removePrefix("- ").removePrefix("* ").trim()
            text==clause || text.removeSuffix(".")==clause || text.removeSuffix("。")==clause
        }
        return found && current()
    }
}
