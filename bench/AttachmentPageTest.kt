package app.vivy.android

fun main() {
    for (glyph in listOf("é","語","🌙")) {
        for (lead in 8189..8193) {
            val original="a".repeat(lead)+glyph+"b".repeat(8200)
            val data=original.toByteArray()
            val joined=StringBuilder()
            var offset=0
            while (offset<data.size) {
                val input=data.copyOfRange(offset,minOf(offset+8193,data.size))
                val size=utf8PageEnd(input)
                check(size in 1..8192)
                joined.append(input.decodeToString(0,size,throwOnInvalidSequence=true))
                offset+=size
            }
            check(original==joined.toString())
        }
    }
    check(utf8PageEnd(ByteArray(8193){0x80.toByte()})==0)
}
