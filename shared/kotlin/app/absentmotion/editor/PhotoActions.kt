package app.absentmotion.editor

import app.absentmotion.assist.AssistStep
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.formatFloats
import app.absentmotion.model.valueAt
import app.absentmotion.ui.editor.panels.withMediaFill

internal const val PHOTO_DEPTH = 0.9f

internal fun Scene.withPhotoDepth(source: Layer, parts: List<Pair<MediaDeclaration, Float>>, name: String, over: Float = 1.06f): Pair<Scene, List<Long>> {
    val zoom = cameraZoom
    val rest = source.at(source.startTime, fps)
    val near = parts.minOfOrNull { it.second } ?: 0f
    var scene = this
    val ids = ArrayList<Long>()
    val base = rest.copy(node = rest.node.copy(attrs = rest.node.attrs - setOf("genIn", "genOut", "genLoop", "parent", "lock"), children = rest.node.children.filterNot { it.name == "effect" }.map { child ->
        if (child.name != "transform") child else child.copy(children = child.children.map { part -> part.valueAt(rest.t)?.let { v -> part.copy(children = part.children.filterNot { it.name == "kf" }).with("value", v) } ?: part })
    }))
    parts.forEachIndexed { i, (media, far) ->
        val z = (far - near) * PHOTO_DEPTH * zoom
        val grow = (1f + z / zoom) * over
        val id = scene.freeLayerId()
        val at = base.location
        val size = base.transform("scale", 1f, 1f)
        val layer = base.withId(id).withMediaFill(media).let { it.copy(node = it.node.with("label", "$name ${i + 1}")) }
            .withTransform("location", width / 2f + (at[0] - width / 2f) * grow, height / 2f + (at[1] - height / 2f) * grow, z)
            .withTransform("scale", size[0] * grow, size.getOrElse(1) { size[0] } * grow)
        scene = scene.add(layer, listOf(media))
        ids += id
    }
    return scene.update(source.id) { it.withHidden(true) } to ids
}

internal suspend fun EditorState.addPhotoDepth(context: android.content.Context, kit: AssistKit, sourceId: Long, slices: List<app.absentmotion.ai.PhotoSlice>, move: String): Boolean {
    val parts = slices.mapNotNull { slice ->
        val declared = app.absentmotion.media.imageDeclaration(context, android.net.Uri.fromFile(slice.file)) ?: return@mapNotNull null
        (keepCopy(context, declared, always = true).takeIf { store.inMediaFolder(it.uri) } ?: return@mapNotNull null) to slice.far
    }
    val source = scene.layer(sourceId) ?: return false
    if (parts.size < 2) return false
    edit { now ->
        val (made, _) = now.withPhotoDepth(source, parts, source.label.ifBlank { "Photo" }, when (move) { "push-in" -> 1.06f; "orbit" -> 1.48f; else -> 1.3f })
        val seconds = ((source.endTime - source.startTime) / 1000f).coerceIn(0.5f, 10f)
        kit.hands.run(made, listOf(AssistStep.of("do" to "camera", "id" to move, "depth" to true, "start" to source.startTime / 1000f, "seconds" to seconds))).scene
    }
    return true
}

internal suspend fun EditorState.addStyled(context: android.content.Context, sourceId: Long, made: app.absentmotion.ai.AiMedia): Boolean {
    val kept = keepCopy(context, made.declaration, always = true).takeIf { store.inMediaFolder(it.uri) } ?: return false
    val source = scene.layer(sourceId) ?: return false
    val id = scene.freeLayerId()
    edit { now -> now.withMedia(kept).let { s -> s.addAbove(source.withId(id).withMediaFill(kept).withLabel(source.label), source.id) }.update(source.id) { it.withHidden(true) } }
    selectedId = id
    return true
}
