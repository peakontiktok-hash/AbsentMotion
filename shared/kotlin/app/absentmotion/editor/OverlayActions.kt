package app.absentmotion.editor

import app.absentmotion.effects.EffectCatalog
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Layer
import app.absentmotion.model.Overlay
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.layerNode

private const val PREVIEW_WIDTH = 960
private const val PREVIEW_HEIGHT = 540

fun EditorState.addOverlay(overlay: Overlay): Boolean {
    val effects = EffectCatalog.read(settings.context)
    val attrs = newLayerAttrs(AppText.get(overlay.label))
    if (scene.totalTime > 0) {
        attrs["startTime"] = "0"
        attrs["endTime"] = "${scene.totalTime}"
    }
    addAndSelect(overlay.layerNode(attrs, scene.width, scene.height) { effects.find(it)?.instance() })
    return true
}

internal fun EditorState.overlayPreview(overlay: Overlay): Scene? = EffectCatalog.read(settings.context).let { effects ->
    val base = Layer(XmlNode("shape", mapOf("id" to "1", "startTime" to "0", "endTime" to "4000", "fillType" to "color", "s" to ".rect"), listOf(
        XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "480,270,0")))),
        XmlNode("fillColor", mapOf("value" to "#ff4a5878")), XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to "480,270")),
    )))
    Scene.parse("""<scene width="$PREVIEW_WIDTH" height="$PREVIEW_HEIGHT" fps="30" totalTime="4000" bgcolor="#ff4a5878"></scene>""").add(base)
        .add(Layer(overlay.layerNode(mapOf("id" to "2", "startTime" to "0", "endTime" to "4000"), PREVIEW_WIDTH, PREVIEW_HEIGHT) { effects.find(it)?.instance() }))
}
