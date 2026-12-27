package app.vivy.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/** Each registered renderer owns its input contract. No second kind list in the parser. */
internal object ComponentLibrary {
    enum class Interaction { None, Click, Input, Native, List }
    class Definition(
        val interaction: Interaction = Interaction.None,
        val container: Boolean = false,
        val render: @Composable (Node) -> Unit
    )

    class Node(
        val screen: ChatScreen,
        val item: ScreenSpec.Component,
        val row: JSONObject?,
        val modifier: Modifier,
        val tag: String
    ) {
        val label get() = screen.label(tag)
        val enabled get() = item.definition.interaction != Interaction.Native || !screen.working ||
            item.value == "describe" || item.value == "model.info" || Operations.isAttachment(item.value)
        val ink get() = Color(screen.spec.ink)
        val shape get() = RoundedCornerShape(16.dp)
        fun click(value: String = "") = screen.click(tag,value)
        fun input(value: String) = screen.input(tag,value)

        @Composable
        fun children(scope: JSONObject? = row) {
            for (id in item.children) key(id) { Component(screen,id,scope) }
        }
    }

    private val button: @Composable (Node) -> Unit = { n ->
        val placement = n.screen.spec.placements[n.item.id]
        val inline = placement == "composerStart" || placement == "composerEnd"
        val shape = if (inline) RoundedCornerShape(50) else n.shape
        val button = n.modifier.clip(shape).background(Color(n.screen.spec.bubble))
            .clickable(role=Role.Button,enabled=n.enabled) { n.click() }
        if (inline) {
            Box(button.sizeIn(minWidth=42.dp,minHeight=42.dp).padding(horizontal=8.dp),
                contentAlignment=Alignment.Center) {
                Text(n.label,color=n.ink,fontSize=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        } else {
            Text(n.label,button.padding(horizontal=16.dp,vertical=12.dp),
                color=n.ink,fontSize=16.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }

    private val entries: Map<String, Definition> = mapOf(
        "text" to Definition { n ->
            Text(n.label,n.modifier.padding(10.dp),fontSize=n.screen.spec.body.sp)
        },
        "button" to Definition(Interaction.Click,render=button),
        "native" to Definition(Interaction.Native,render=button),
        "field" to Definition(Interaction.Input) { n ->
            OutlinedTextField(n.screen.bindings.optString(n.tag),{
                if (it.length <= 4000) n.input(it)
            },n.modifier,label={ Text(n.screen.template(n.item.label,n.row)) },
                singleLine=true,shape=n.shape,enabled=n.enabled)
        },
        "list" to Definition(Interaction.List) { n ->
            val rows = n.screen.bindings.optJSONArray(n.item.id)
            Column(n.modifier.heightIn(min=42.dp)) {
                if (rows == null || rows.length() == 0) {
                    Text(n.item.label,Modifier.padding(12.dp),color=n.ink.copy(alpha=.6f))
                } else for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    Text(row.getString("label"),Modifier.fillMaxWidth().control(n.screen,n.tag+"/"+i).clip(n.shape)
                        .clickable(enabled=n.enabled,role=Role.Button) { n.click(row.getString("key")) }
                        .padding(14.dp),maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
        },
        "row" to Definition(container=true) { n ->
            Row(n.modifier,horizontalArrangement=Arrangement.spacedBy(n.item.gap.dp),
                verticalAlignment=Alignment.CenterVertically) {
                for (id in n.item.children) key(id) {
                    val weight = n.screen.spec.custom.getValue(id).weight
                    val child = if (weight == 0) Modifier else Modifier.weight(weight.toFloat())
                    Component(n.screen,id,n.row,child)
                }
            }
        },
        "column" to Definition(container=true) { n ->
            Column(n.modifier,verticalArrangement=Arrangement.spacedBy(n.item.gap.dp)) {
                n.children()
            }
        },
        "repeat" to Definition(container=true) { n ->
            val rows = n.screen.bindings.optJSONArray(n.item.id)
            Column(n.modifier,verticalArrangement=Arrangement.spacedBy(n.item.gap.dp)) {
                if (rows == null || rows.length() == 0) {
                    if (n.item.label.isNotBlank()) Text(n.item.label,color=n.ink.copy(alpha=.6f))
                } else for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    key(row.getString("key")) { n.children(row) }
                }
            }
        }
    )

    fun resolve(kind: String): Definition = requireNotNull(entries[kind]) { "Unknown kind $kind" }
}

@Composable
internal fun Component(s: ChatScreen, id: String, row: JSONObject? = null, modifier: Modifier = Modifier) {
    val item = s.spec.custom.getValue(id)
    if (item.visibleWhen.isNotEmpty() && !s.bindings.optBoolean(item.visibleWhen)) return
    val tag = if (row == null) id else id + "[" + row.getString("key") + "]"
    val base = modifier.control(s,tag).padding(item.padding.dp)
    item.definition.render(ComponentLibrary.Node(s,item,row,base,tag))
}
