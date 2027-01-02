package app.absentmotion.editor

import app.absentmotion.ai.AI_TAG
import app.absentmotion.ai.Limb
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.valueAt
import app.absentmotion.ui.editor.panels.withMediaFill
import kotlin.math.max

internal class LimbLayer(val limb: Limb, val name: String, val media: MediaDeclaration, val u: Float, val v: Float, val on: Limb? = null)

private fun Layer.still(): Layer = copy(node = node.copy(
    attrs = node.attrs - setOf("genIn", "genOut", "genLoop", "parent", "lock"),
    children = node.children.filterNot { it.name == AI_TAG || it.name == "effect" }.map { child ->
        if (child.name != "transform") child else child.copy(children = child.children.map { part ->
            part.valueAt(t)?.let { value -> part.copy(children = part.children.filterNot { it.name == "kf" }).with("value", value) } ?: part
        })
    },
))

internal fun Scene.withLimbs(source: Layer?, pieces: List<LimbLayer>, frame: Int, seconds: Int, atMs: Int): Pair<Scene, Long?> {
    if (pieces.isEmpty()) return this to null
    var scene = this
    val ids = HashMap<Limb, Long>()
    val rest = source?.at(atMs.coerceIn(source.startTime, source.endTime), fps)?.still()
    for (piece in pieces) {
        val id = Layer.newId()
        val base = if (rest != null) rest.withId(id).withMediaFill(piece.media) else scene.imageLayer(piece.media, frame, seconds)?.withId(id) ?: continue
        scene = scene.add(base.copy(node = base.node.with("label", piece.name)), listOf(piece.media))
        ids[piece.limb] = id
    }
    val when0 = scene.layer(ids.values.firstOrNull() ?: return this to null)?.let { atMs.coerceIn(it.startTime, it.endTime) } ?: atMs
    for (piece in pieces) {
        val id = ids[piece.limb] ?: continue
        val layer = scene.layer(id) ?: continue
        val half = layer.node.children.firstOrNull { it.name == "property" && it["name"] == "size" }?.valueAt(0f)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size >= 2 } ?: continue
        val k = max(2 * half[0] / piece.media.width, 2 * half[1] / piece.media.height)
        scene = scene.withPivotMoved(id, when0, (piece.u - 0.5f) * piece.media.width * k, (piece.v - 0.5f) * piece.media.height * k)
    }
    for (piece in pieces.sortedBy { generateSequence(it.limb) { l -> l.parent }.count() + (if (it.on != null) 8 else 0) }) {
        val id = ids[piece.limb] ?: continue
        val parent = piece.on?.let(ids::get) ?: generateSequence(piece.limb.parent) { it.parent }.firstNotNullOfOrNull { ids[it] } ?: continue
        scene = scene.parented(listOf(id), parent, when0).first
    }
    if (source != null) scene = scene.update(source.id) { it.copy(node = it.node.with("hidden", "true")) }
    return scene to ids[Limb.Torso]
}

internal suspend fun EditorState.addLimbs(context: android.content.Context, sourceId: Long?, files: List<LimbFile>) {
    val pieces = files.mapNotNull { file ->
        val declared = app.absentmotion.media.imageDeclaration(context, android.net.Uri.fromFile(file.file)) ?: return@mapNotNull null
        val kept = keepCopy(context, declared, always = true).takeIf { store.inMediaFolder(it.uri) } ?: return@mapNotNull null
        LimbLayer(file.limb, file.name, kept, file.u, file.v, file.on)
    }
    if (pieces.isEmpty()) return
    val source = sourceId?.let(scene::layer)
    var root: Long? = null
    oneStep { edit { now -> now.withLimbs(source, pieces, frame, settings.defaultLayerDuration, sampleMs).also { root = it.second }.first } }
    root?.let { id ->
        MultiSelect.clear()
        selectedId = id
        panel = EditorPanel.Tools
    }
}

internal class LimbFile(val limb: Limb, val name: String, val file: java.io.File, val u: Float, val v: Float, val on: Limb? = null)
