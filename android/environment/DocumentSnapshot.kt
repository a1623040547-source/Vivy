package app.vivy.android

import android.text.Html
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.LinkOption

// Keep the page bound to the exact message. Never open a path extracted from Markdown.
internal fun Attachments.Ref.isDocument() = source=="delivery" &&
    (stored.endsWith(".md") || stored.endsWith(".html"))

internal data class DocumentText(val body:String,val headingMarker:String?=null)
internal fun readDocument(host:Main,thread:String,seq:Int,ref:Attachments.Ref):DocumentText {
    require(ref.isDocument())
    val files=AttachmentFiles(host)
    val file=files.resolve(thread,seq,ref)
    val length=file.length()
    require(length in 1..DeliveredDocument.MAX.toLong())
    val bytes=ByteArray(length.toInt())
    DataInputStream(Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS)).use {
        it.readFully(bytes)
        check(it.read()==-1)
    }
    val text=DeliveredDocument.verified(bytes,thread,seq,ref.stored)
    check(files.resolve(thread,seq,ref)==file)
    if(ref.stored.endsWith(".md")) return DocumentText(text)
    val heading=java.util.UUID.randomUUID().toString()
    val separated=text.replace(Regex("""(?i)<(/?)h([1-6])(?:\s[^>]*)?>""")) { tag ->
        if(tag.groupValues[1].isEmpty()) "<p>"+heading+tag.groupValues[2]+" " else "<p>"
    }
    val plain=PublicSource.stripMarkup(separated,true).replace("\n","<br>")
    val body=Html.fromHtml(plain,Html.FROM_HTML_MODE_COMPACT).toString().trim().also { check(it.isNotEmpty()) }
    return DocumentText(body,heading)
}
