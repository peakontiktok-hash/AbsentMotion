package app.absentmotion.editor

import android.content.Context
import androidx.annotation.StringRes
import app.absentmotion.R
import app.absentmotion.assist.AssistBrain
import app.absentmotion.assist.AssistComposer
import app.absentmotion.assist.AssistFilter
import app.absentmotion.assist.AssistFinder
import app.absentmotion.assist.AssistHands
import app.absentmotion.assist.AssistStep
import app.absentmotion.assist.CompBrief
import app.absentmotion.assist.CompKind
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Animations
import app.absentmotion.model.CameraMove
import app.absentmotion.model.Layer
import app.absentmotion.model.Overlays
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.model.TransitionKind
import app.absentmotion.ui.home.toolInfo

internal class AssistKit(context: Context) {
    val effects: EffectCatalog = EffectCatalog.read(context)
    val filter = AssistFilter(context.assets.open("assist/filter.bin").use { it.readBytes() })
    val finder = AssistFinder(context.assets.open("assist/finder.bin").use { it.readBytes() }).also { finder ->
        for (e in effects.listed()) if (e.isAdded) finder.add("effect:${e.id}", "${e.name} ${e.name} ${e.description} ${e.aliases.joinToString(" ")}")
    }
    val brain = AssistBrain(finder) { query -> if (query.length < 2) emptyList() else effects.listed().filter { it.name.equals(query, true) }.map { "effect:${it.id}" } }
    val hands: AssistHands

    init {
        ShapeCatalog.load(context)
        hands = AssistHands(effects, ShapeCatalog.all, filter)
    }

    fun name(key: String): String? {
        val id = key.substringAfter(':')
        return when (key.substringBefore(':')) {
            "effect" -> effects.find(id)?.takeIf { it.available }?.name
            "overlay" -> Overlays.find(id)?.label?.let(AppText::get)
            "motion", "text" -> Animations.find(id)?.label?.let(AppText::get)
            "transition" -> TransitionKind.entries.firstOrNull { it.id == id }?.label?.let(AppText::get)
            "camera" -> CameraMove.entries.firstOrNull { it.id == id }?.label?.let(AppText::get)
            "tool" -> AppText.get(toolInfo(id).title)
            "do" -> Guides[id]?.first?.let(AppText::get)
            else -> null
        }
    }

    fun place(key: String): String {
        val id = key.substringAfter(':')
        return when (key.substringBefore(':')) {
            "effect" -> effects.find(id)?.let { e -> AppText.get(R.string.assist_in_effects, effects.categories.firstOrNull { it.first == e.category }?.second ?: "") }.orEmpty()
            "overlay" -> AppText.get(R.string.assist_in_tools, AppText.get(R.string.overlay_title))
            "motion" -> AppText.get(R.string.assist_in_animation)
            "text" -> AppText.get(R.string.assist_in_tools, AppText.get(R.string.text_motion_title))
            "transition" -> AppText.get(R.string.assist_in_transition)
            "camera" -> AppText.get(R.string.assist_in_camera)
            "tool" -> AppText.get(toolInfo(id).about)
            else -> Guides[id]?.second?.let(AppText::get).orEmpty()
        }
    }

    fun step(key: String): AssistStep? {
        val id = key.substringAfter(':')
        return when (key.substringBefore(':')) {
            "effect" -> AssistStep.of("do" to "effect", "id" to id, "on" to "selected")
            "overlay" -> AssistStep.of("do" to "overlay", "id" to id)
            "motion" -> AssistStep.of("do" to "animate", "id" to id, "slot" to "in", "on" to "selected")
            "text" -> AssistStep.of("do" to "animate", "id" to id, "slot" to "in", "on" to "selected", "seconds" to 1)
            "transition" -> AssistStep.of("do" to "transition", "id" to id, "on" to "media")
            "camera" -> AssistStep.of("do" to "camera", "id" to id)
            else -> null
        }
    }

    fun line(step: AssistStep): String {
        val what = when (step.kind) {
            "effect", "uneffect" -> name("effect:" + if ('.' in step.id) step.id else "absent.${step.id}")
            "animate" -> name("motion:${step.id}") ?: step.id
            "overlay", "transition", "camera" -> name("${step.kind}:${step.id}")
            "text" -> step.json.optString("text").take(40)
            "shape" -> step.json.optString("shape")
            "adjust" -> step.json.optJSONArray("effects")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id")?.let { id -> name("effect:" + if ('.' in id) id else "absent.$id") } } }.orEmpty().joinToString(", ").ifEmpty { step.json.optString("name") }
            else -> null
        }.orEmpty()
        return AppText.get(when (step.kind) {
            "effect", "overlay", "background", "shape", "adjust" -> R.string.assist_step_add
            "uneffect", "remove" -> R.string.assist_step_remove
            "animate", "key" -> R.string.assist_step_animate
            "transition" -> R.string.assist_step_transition
            "camera" -> R.string.assist_step_camera
            "text" -> R.string.assist_step_text
            "marker" -> R.string.assist_step_marker
            else -> R.string.assist_step_change
        }, when {
            what.isNotEmpty() -> what
            step.kind == "background" -> AppText.get(R.string.assist_background)
            else -> ""
        }).trim().trimEnd(':')
    }

    companion object {
        private val Guides: Map<String, Pair<Int, Int>> = mapOf(
            "text" to (R.string.assist_do_text to R.string.assist_how_text), "stack" to (R.string.camera_stack to R.string.assist_how_stack), "letters" to (R.string.assist_do_letters to R.string.assist_how_letters),
            "graph" to (R.string.curve_helper to R.string.assist_how_graph), "export" to (R.string.assist_do_export to R.string.assist_how_export), "split" to (R.string.assist_do_split to R.string.assist_how_split),
            "speed" to (R.string.edit_panel_time_remapping to R.string.assist_how_speed), "blend" to (R.string.edit_panel_opacity_blend to R.string.assist_how_blend), "mask" to (R.string.assist_do_mask to R.string.assist_how_mask),
            "removebg" to (R.string.assist_do_removebg to R.string.assist_how_removebg), "removeobj" to (R.string.assist_do_removeobj to R.string.assist_how_removeobj), "captions" to (R.string.assist_do_captions to R.string.assist_how_captions),
            "beats" to (R.string.assist_do_beats to R.string.assist_how_beats), "comp" to (R.string.assist_tab_comp to R.string.assist_how_comp), "look" to (R.string.assist_tab_look to R.string.assist_how_look),
        )
        @Volatile private var made: AssistKit? = null
        fun of(context: Context): AssistKit = made ?: synchronized(this) { made ?: AssistKit(context.applicationContext).also { made = it } }
        fun forget() { made = null }
    }
}

internal val EditorState.chosenForAssist: Set<Long> get() = MultiSelect.ids.takeIf { MultiSelect.active && it.isNotEmpty() } ?: setOfNotNull(selectedId)

internal fun EditorState.assist(kit: AssistKit, steps: List<AssistStep>): Int {
    val result = kit.hands.run(scene, steps, chosenForAssist, timeMs)
    if (result.done == 0) return 0
    edit { result.scene }
    result.made.lastOrNull()?.takeIf { selectedId == null }?.let { id -> if (scene.layer(id)?.locked == false) selectedId = id }
    return result.done
}

internal fun compScene(kit: AssistKit, brief: CompBrief, seed: Int, fps: Int): Scene {
    val empty = Scene.create("", brief.width, brief.height, fps, 0xFF000000.toInt())
    return kit.hands.run(empty, AssistComposer.compose(brief, seed)).scene
}

internal fun EditorState.addComp(kit: AssistKit, brief: CompBrief, seed: Int): Boolean {
    val own = brief.kind == CompKind.Showcase && brief.media.isNotEmpty()
    if (own || scene.layers.isEmpty()) {
        val steps = AssistComposer.compose(brief, seed)
        val result = kit.hands.run(scene, steps)
        if (result.done == 0) return false
        edit { result.scene }
        return true
    }
    val made = compScene(kit, brief, seed, scene.fps)
    val layers = made.layers.filter { it.kind != "camera" }
    if (layers.isEmpty()) return false
    val start = scene.frameStart(frame)
    val attrs = linkedMapOf("id" to "${scene.freeLayerId()}", "label" to AppText.get(R.string.assist_tab_comp), "startTime" to "$start", "endTime" to "${scene.endTimeFor(frame, made.totalTime)}")
    addAndSelect(scene.groupNode(attrs, layers.map { it.node }, made.totalTime))
    return true
}
