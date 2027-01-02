package app.absentmotion.room

import app.absentmotion.library.LiveMediaIndex
import app.absentmotion.library.LiveMediaItem
import app.absentmotion.library.LiveLinkMediaScheme
import app.absentmotion.library.MediaAccess
import app.absentmotion.library.ScenePatchData
import app.absentmotion.library.computeScenePatch
import app.absentmotion.library.liveMediaFileName
import app.absentmotion.library.parseLiveMediaUri
import app.absentmotion.library.parseValidatedScene
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.mapMediaUris
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.KeyPair
import java.util.Base64
import java.util.IdentityHashMap
import java.util.zip.Deflater
import java.util.zip.Inflater

internal class RoomPerson(val slot: Int, val name: String, val me: Boolean = false)
internal class RoomCursor(val slot: Int, val x: Float, val y: Float, val layer: Long, val at: Long)
internal class RoomLine(val slot: Int, val name: String, val text: String, val mine: Boolean)
internal class RoomKnock(val slot: Int, val name: String, val check: String)
internal enum class RoomEnd { Left, Ended, Removed, Lost, Refused, Full, NoRoom, NeedCode, Busy }

internal interface RoomStage {
    fun merge(change: (Scene) -> Scene)
    fun start(scene: Scene, title: String, keep: Boolean) {}
    fun openMedia(uri: String): InputStream?
    fun people(list: List<RoomPerson>) {}
    fun knock(knock: RoomKnock) {}
    fun waiting(check: String) {}
    fun cursor(cursor: RoomCursor) {}
    fun line(line: RoomLine) {}
    fun media(done: Long, total: Long) {}
    fun unsent(name: String) {}
    fun font(name: String): File? = null
    fun addFont(name: String, file: File) {}
    fun folder(uri: String): File? = null
    val calm: Boolean get() = false
    fun verify(work: () -> Boolean, then: (Boolean) -> Unit) = then(work())
    fun ended(why: RoomEnd)
}

private fun idOf(node: XmlNode) = node["id"]?.toLongOrNull() ?: 0L

internal fun roomMoved(base: Scene, next: Scene): Boolean {
    val a = base.node.children.filter { it.name in Scene.LAYER_TAGS }.map(::idOf)
    val b = next.node.children.filter { it.name in Scene.LAYER_TAGS }.map(::idOf)
    if (a == b) return false
    val both = a.toHashSet().also { it.retainAll(b.toHashSet()) }
    return a.filter { it in both } != b.filter { it in both }
}

internal fun roomArrange(scene: Scene, order: List<Long>): Scene {
    val layers = scene.node.children.filter { it.name in Scene.LAYER_TAGS }
    val at = HashMap<Long, Int>()
    order.forEachIndexed { i, id -> at[id] = i }
    if (layers.any { idOf(it) !in at }) return scene
    val sorted = layers.sortedBy { at.getValue(idOf(it)) }
    return if (sorted == layers) scene else Scene(scene.node.copy(children = scene.node.children.filter { it.name !in Scene.LAYER_TAGS } + sorted))
}

internal fun roomMerge(base: Scene, patch: ScenePatchData, fresh: Set<Long>, skip: Set<Long> = emptySet(), moved: Boolean = true): Scene {
    val attrs = LinkedHashMap(base.node.attrs)
    patch.sceneAttrsDel.forEach { attrs.remove(it) }
    attrs.putAll(patch.sceneAttrsPut)
    val rest = base.node.children.filter { it.name !in Scene.LAYER_TAGS }
    val plain = if (!patch.nonLayerChanged) rest else {
        val uris = patch.nonLayerNodes.filter { it.name == "media" }.mapTo(HashSet()) { it["uri"] }
        patch.nonLayerNodes + rest.filter { it.name == "media" && it["uri"] !in uris }
    }
    val gone = patch.layersRemove.toHashSet() - skip
    val layers = LinkedHashMap<Long, XmlNode>()
    for (child in base.node.children) if (child.name in Scene.LAYER_TAGS && idOf(child) !in gone) layers[idOf(child)] = child
    for ((id, node) in patch.layersPut) if (id !in skip && (id in layers || id in fresh)) layers[id] = node
    val order = ArrayList<Long>()
    if (!moved) {
        val old = base.node.children.filter { it.name in Scene.LAYER_TAGS }.mapTo(LinkedHashSet(), ::idOf)
        old.filterTo(order) { it in layers }
        var last: Long? = null
        for (id in patch.layerOrder) {
            if (id !in layers) continue
            if (id !in old) order.add(last?.let { order.indexOf(it) + 1 } ?: 0, id)
            last = id
        }
    } else patch.layerOrder.filterTo(order) { it in layers }
    val placed = order.toHashSet()
    var before: Long? = null
    for (id in layers.keys) {
        if (placed.add(id)) { val at = before?.let { order.indexOf(it) + 1 } ?: 0; order.add(at, id) }
        before = id
    }
    return Scene(XmlNode(base.node.name, attrs, plain + order.map(layers::getValue), base.node.text))
}

internal class RoomTalk(
    private val host: Boolean, private val code: RoomCode, private val myName: String, private val mediaDir: File, private val stage: RoomStage, private val filter: (String) -> String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Person(val slot: Int, val name: String, val id: ByteArray, val wrap: ByteArray?)
    private class Knock(val name: String, val id: ByteArray, val key: ByteArray, val check: String)
    private class Parts(val count: Int, val kind: Int) { val got = arrayOfNulls<ByteArray>(count); var size = 0 }
    private class Receiving(val item: LiveMediaItem, val file: File) { var at = 0L; var asked = 0L; var tries = 0 }
    private class Extra(val kind: String, val owner: String, val name: String, val item: LiveMediaItem) {
        fun json(): JSONObject = JSONObject().put("kind", kind).put("for", owner).put("name", name).put("hash", item.hash).put("size", item.size)
    }
    private class Sent(val ids: Set<Long>, val shape: Boolean)
    private class Change(val apply: (Scene) -> Scene, val nodes: LinkedHashMap<Long, XmlNode>?)

    lateinit var pipe: RoomPipe
    var keep = false
    private val lock = Any()
    private val me = RoomCrypto.bytes(8)
    private val pair: KeyPair = RoomCrypto.pair()
    private val index = LiveMediaIndex()
    private val people = LinkedHashMap<Int, Person>()
    private val knocks = HashMap<Int, Knock>()
    private val parts = HashMap<String, Parts>()
    private val mediaFor = ArrayDeque<Triple<Int, LiveMediaItem, String>>()
    private val wanted = LinkedHashMap<String, Receiving>()
    private val checking = HashSet<String>()
    private val pending = LinkedHashMap<Long, Sent>()
    private val unapplied = ArrayList<Change>()
    private val extras = LinkedHashMap<String, Extra>()
    private val theirs = LinkedHashMap<String, Extra>()
    private val later = HashMap<String, MutableSet<Int>>()
    private val failed = HashMap<String, Long>()
    private val sentAs = HashMap<String, String>()
    private val mine = HashMap<Long, Long>()
    private val stored = HashMap<String, File>()
    private var wired = IdentityHashMap<XmlNode, XmlNode>()
    private var marks = IdentityHashMap<XmlNode, ByteArray>()
    private var revision = 0
    private var wiredAt = -1
    private var lastLocal: XmlNode? = null
    private var lastRevision = -1
    private var lastPush = 0L
    private var lastFlush = 0L
    private var lastCursor = 0L
    private val chatTimes = ArrayDeque<Long>()
    private val knockTimes = ArrayDeque<Long>()
    private var seal: RoomSeal? = null
    private var sealBefore: RoomSeal? = null
    private var sealSwitch = 0L
    private var resynced = 0L
    private var slot = 0
    private var mirror: Scene? = null
    private var local: Scene? = null
    private var counter = 0L
    private var seq = 0L
    private var messages = 0
    private var cursorNext: ByteArray? = null
    private var lastState = 0L
    private var hostAway = 0L
    private var offering: Offering? = null
    private var finished = false

    private class Offering(val slot: Int, val item: LiveMediaItem, val input: InputStream) { var at = 0L }

    val check: String = checkOf(pair.public.encoded)

    private fun checkOf(key: ByteArray): String = (ByteBuffer.wrap(RoomCrypto.sha("absent-check".toByteArray(), code.joinKey, key)).int.toLong() and 0xFFFFFFFFL).rem(1_000_000).toString().padStart(6, '0').chunked(3).joinToString(" ")

    fun startHost(scene: Scene) = synchronized(lock) {
        seal = RoomSeal(RoomCrypto.bytes(32), 1, me)
        index.allowExisting(scene)
        local = scene
        mirror = Scene(scene.node.copy(children = emptyList()))
        mirror = wire(scene)
    }

    fun text(raw: String): Unit = synchronized(lock) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val id = json.optInt("id")
        when (json.optString("t")) {
            "hi" -> {
                slot = json.optInt("you")
                hostAway = 0L
                if (host) { people[slot] = Person(slot, myName, me, null); tellPeople() } else if (seal == null) knock()
            }
            "out" -> if (id == 1 && !host) hostAway = now() else if (host) leave(id)
            "in" -> if (id == 1 && !host) { hostAway = 0L; seal?.let { say(1, RESYNC, ByteArray(0)) } }
        }
    }

    private fun knock() {
        val body = JSONObject().put("key", b64(pair.public.encoded)).put("id", b64(me)).put("name", myName.take(NAME))
        pipe.send(1, byteArrayOf(KNOCK.toByte()) + RoomCrypto.seal(code.joinKey, body.toString().toByteArray(), "knock".toByteArray()))
        stage.waiting(check)
    }

    fun data(from: Int, frame: ByteArray): Unit = synchronized(lock) {
        if (finished || frame.isEmpty()) return
        val body = frame.copyOfRange(1, frame.size)
        runCatching {
            when (frame[0].toInt()) {
                KNOCK -> if (host) knocked(from, body)
                WELCOME -> if (!host && from == 1) welcomed(body)
                SEALED -> {
                    val person = people[from] ?: return
                    val opened = seal?.unwrap(from, body, person.id) ?: sealBefore?.unwrap(from, body, person.id) ?: return
                    gather(from, opened)
                }
            }
        }
        Unit
    }

    private fun knocked(from: Int, body: ByteArray) {
        knockTimes.addLast(now())
        while (knockTimes.isNotEmpty() && now() - knockTimes.first() > 60_000) knockTimes.removeFirst()
        if (knockTimes.size > 20 || from in people || body.size > 2048) return
        val json = JSONObject(String(RoomCrypto.open(code.joinKey, body, "knock".toByteArray()) ?: return, Charsets.UTF_8))
        val key = unb64(json.getString("key"))
        val id = unb64(json.getString("id"))
        if (id.size != 8 || RoomCrypto.publicKey(key, pair) == null || people.values.any { it.id.contentEquals(id) }) return
        val name = filter(json.optString("name")).filterNot { it.isISOControl() }.trim().take(NAME).ifEmpty { "Guest" }
        knocks[from] = Knock(name, id, key, checkOf(key))
        stage.knock(RoomKnock(from, name, checkOf(key)))
    }

    fun answer(slot: Int, yes: Boolean): Unit = synchronized(lock) {
        val guest = knocks.remove(slot) ?: return
        if (!yes) { kick(slot); return }
        val other = RoomCrypto.publicKey(guest.key, pair) ?: return
        val wrap = RoomCrypto.agree(pair, other, pair.public.encoded, guest.key)
        people[slot] = Person(slot, guest.name, guest.id, wrap)
        renew(slot)
        sendAll(slot)
    }

    private fun renew(newcomer: Int? = null) {
        val fresh = RoomCrypto.bytes(32)
        val epoch = (seal?.epoch ?: 0) % 250 + 1
        for (p in people.values) {
            val wrap = p.wrap ?: continue
            val inner = JSONObject().put("key", b64(fresh)).put("epoch", epoch).put("keep", keep).put("you", p.slot).put("people", roster())
            val body = JSONObject().put("host", b64(pair.public.encoded)).put("in", b64(RoomCrypto.seal(wrap, inner.toString().toByteArray(), ("welcome" + p.slot).toByteArray())))
            pipe.send(p.slot, byteArrayOf(WELCOME.toByte()) + RoomCrypto.seal(code.joinKey, body.toString().toByteArray(), "welcome".toByteArray()))
        }
        switchTo(RoomSeal(fresh, epoch, me))
        tellPeople()
        if (newcomer != null) offering?.let { runCatching { it.input.close() }; offering = null }
    }

    private fun switchTo(next: RoomSeal) {
        sealBefore?.forget()
        sealBefore = seal
        sealSwitch = now()
        seal = next
    }

    private fun roster() = JSONArray(people.values.map { JSONObject().put("slot", it.slot).put("name", it.name).put("id", b64(it.id)) })

    private fun welcomed(body: ByteArray) {
        val outer = JSONObject(String(RoomCrypto.open(code.joinKey, body, "welcome".toByteArray()) ?: return, Charsets.UTF_8))
        val hostKey = unb64(outer.getString("host"))
        val other = RoomCrypto.publicKey(hostKey, pair) ?: return
        if (pinned != null && !pinned.contentEquals(hostKey)) return
        val wrap = RoomCrypto.agree(pair, other, hostKey, pair.public.encoded)
        val inner = JSONObject(String(RoomCrypto.open(wrap, unb64(outer.getString("in")), ("welcome$slot").toByteArray()) ?: return, Charsets.UTF_8))
        val key = unb64(inner.getString("key"))
        if (key.size != 32) return
        pinned = hostKey
        keep = inner.optBoolean("keep")
        people.clear()
        val list = inner.getJSONArray("people")
        for (i in 0 until minOf(list.length(), 8)) list.getJSONObject(i).let { p -> people[p.getInt("slot")] = Person(p.getInt("slot"), p.getString("name").take(NAME), unb64(p.getString("id")), null) }
        switchTo(RoomSeal(key, inner.getInt("epoch"), me))
        wanted.values.forEach { it.asked = 0L }
        tellPeople()
    }

    private var pinned: ByteArray? = null

    private fun leave(gone: Int) {
        knocks.remove(gone)
        if (people.remove(gone) != null) { mediaFor.removeAll { it.first == gone }; offering?.takeIf { it.slot == gone }?.let { runCatching { it.input.close() }; offering = null }; renew() }
    }

    fun kick(slot: Int) = synchronized(lock) { if (host && slot > 1) { pipe.order("""{"t":"kick","id":$slot}"""); leave(slot) } }

    private fun tellPeople() = stage.people(people.values.sortedBy { it.slot }.map { RoomPerson(it.slot, it.name, it.slot == slot) })

    private fun say(to: Int, kind: Int, body: ByteArray) {
        val s = seal ?: return
        val id = ++messages
        val count = maxOf(1, (body.size + PART - 1) / PART)
        for (i in 0 until count) {
            val piece = body.copyOfRange(i * PART, minOf(body.size, (i + 1) * PART))
            val head = ByteBuffer.allocate(9).put(kind.toByte()).putInt(id).putShort(i.toShort()).putShort(count.toShort()).array()
            pipe.send(to, byteArrayOf(SEALED.toByte()) + s.wrap(slot, head + piece))
        }
    }

    private fun gather(from: Int, opened: ByteArray) {
        if (opened.size < 9) return
        val head = ByteBuffer.wrap(opened)
        val kind = head.get().toInt()
        val id = head.int
        val at = head.short.toInt() and 0xFFFF
        val count = head.short.toInt() and 0xFFFF
        val piece = opened.copyOfRange(9, opened.size)
        if (count !in 1..MAX_PARTS || at >= count) return
        if (count == 1) return heard(from, kind, piece)
        val name = "$from:$id"
        if (name !in parts && parts.keys.count { it.startsWith("$from:") } >= 4) return
        val whole = parts.getOrPut(name) { Parts(count, kind) }
        if (whole.count != count || whole.kind != kind || whole.got[at] != null) return
        whole.got[at] = piece
        whole.size += piece.size
        if (whole.got.any { it == null }) return
        parts.remove(name)
        heard(from, kind, ByteArrayOutputStream(whole.size).also { out -> whole.got.forEach { out.write(it!!) } }.toByteArray())
    }

    private fun heard(from: Int, kind: Int, body: ByteArray) {
        when (kind) {
            STATE -> if (from == 1 && !host) state(JSONObject(inflate(body)))
            EDIT -> if (host) fromGuest(from, JSONObject(inflate(body))) else if (from == 1) fromHost(JSONObject(inflate(body)))
            CURSOR -> if (body.size == 16) ByteBuffer.wrap(body).let { b -> stage.cursor(RoomCursor(from, b.float.takeIf { it.isFinite() }?.coerceIn(-2f, 3f) ?: return, b.float.takeIf { it.isFinite() }?.coerceIn(-2f, 3f) ?: return, b.long, now())) }
            CHAT -> { val text = filter(String(body, Charsets.UTF_8).take(CHAT_MAX)).trim(); if (text.isNotEmpty()) stage.line(RoomLine(from, people[from]?.name ?: return, text, false)) }
            RESYNC -> if (host) sendAll(from)
            CHECK -> if (!host && from == 1 && pending.isEmpty() && parts.isEmpty() && ByteBuffer.wrap(body, 0, 8).long == seq && !hash().contentEquals(body.copyOfRange(8, body.size))) if (mirror != null && !unsent() && now() - resynced > 30_000) { resynced = now(); say(1, RESYNC, ByteArray(0)) }
            WANT -> want(from, String(body, Charsets.UTF_8))
            CHUNK -> chunk(body)
            EXTRAS -> if (from == 1 || host) extras(JSONObject(inflate(body)))
            BYE -> if (from == 1 && !host) finish(RoomEnd.Ended)
        }
    }

    private fun sendAll(to: Int) {
        val scene = mirror ?: return
        if (extras.isNotEmpty()) say(to, EXTRAS, deflate(JSONObject().put("list", JSONArray(extras.values.map { it.json() })).toString()))
        say(to, STATE, deflate(JSONObject().put("seq", seq).put("keep", keep).put("scene", scene.node.toXml()).toString()))
    }

    private fun state(json: JSONObject) {
        val scene = parseValidatedScene(json.getString("scene"))
        seq = json.getLong("seq")
        val first = mirror == null
        flush(true)
        val old = local
        val before = mirror
        val touched = if (old == null || before == null) emptySet() else pending.values.flatMap { it.ids }.toSet() + computeScenePatch(before, 0, wire(old), 0, 0, true, 0).let { it.layersPut.keys + it.layersRemove }
        mirror = scene
        pending.clear()
        ask(scene)
        val fresh = own(scene).let { s ->
            if (old == null || touched.isEmpty()) s else {
                val kept = s.layers.filter { it.id !in touched || old.layer(it.id) != null }.map { l -> if (l.id in touched) old.layer(l.id) ?: l else l }
                s.withLayers(kept + old.layers.filter { l -> l.id in touched && s.layer(l.id) == null })
            }
        }
        if (first) { local = fresh; stage.start(fresh, scene.title, keep) } else {
            queue(Change({ _ -> fresh }, null))
            local = fresh
        }
    }

    private fun own(scene: Scene): Scene = Scene(index.fromWireScene(Scene(scene.node.mapMediaUris { uri -> sentAs[uri] ?: uri })).node)

    private fun queue(change: Change) {
        val last = unapplied.lastOrNull()
        if (change.nodes != null && last?.nodes != null) { last.nodes.putAll(change.nodes); return }
        unapplied += change
    }

    private fun flush(now: Boolean = false) {
        if (unapplied.isEmpty()) return
        val at = now()
        if (!now && stage.calm && at - lastFlush < 300) return
        lastFlush = at
        val list = unapplied.toList()
        unapplied.clear()
        stage.merge { scene -> list.fold(scene) { s, change -> change.apply(s) } }
    }

    fun changed(scene: Scene) = synchronized(lock) { local = unapplied.fold(scene) { s, change -> change.apply(s) } }

    private fun unsent(): Boolean = local?.let { l -> mirror?.let { m -> wire(l).node.children != m.node.children } } == true

    private fun waits(node: XmlNode): Boolean {
        var found = false
        node.mapMediaUris { uri -> if (fresh(uri) && uri !in failed) found = true; uri }
        return found
    }

    private fun fresh(uri: String): Boolean = uri.isNotEmpty() && !uri.startsWith(MediaAccess.BLOCKED) && !uri.startsWith(LiveLinkMediaScheme)

    private fun wireNode(node: XmlNode): XmlNode? {
        val linked = index.toWireScene(Scene(XmlNode("scene", emptyMap(), listOf(node)))).node.children.first()
        if (waits(linked)) return null
        return linked.mapMediaUris { uri ->
            val plain = uri.removePrefix(MediaAccess.BLOCKED)
            when {
                uri.isEmpty() || plain.startsWith(LiveLinkMediaScheme) -> plain
                uri.startsWith(MediaAccess.BLOCKED) -> uri
                else -> (MediaAccess.BLOCKED + plain.substringAfterLast('/').substringAfterLast('\\').takeLast(80)).also { sentAs[it] = uri }
            }
        }
    }

    private fun wire(scene: Scene): Scene {
        val old = if (wiredAt == revision) wired else IdentityHashMap()
        val next = IdentityHashMap<XmlNode, XmlNode>()
        val before by lazy { mirror?.node?.children.orEmpty().filter { it.name in Scene.LAYER_TAGS }.associateBy(::idOf) }
        val children = ArrayList<XmlNode>(scene.node.children.size)
        for (child in scene.node.children) {
            val made = old[child] ?: wireNode(child)
            if (made != null) { next[child] = made; children += made } else if (child.name in Scene.LAYER_TAGS) before[idOf(child)]?.let { children += it }
        }
        wired = next
        wiredAt = revision
        return Scene(XmlNode(scene.node.name, scene.node.attrs, children, scene.node.text))
    }

    private fun indexed(scene: Scene) {
        val uris = LinkedHashSet<String>()
        val fonts = LinkedHashSet<String>()
        fun fontsIn(node: XmlNode) { node["font"]?.takeIf { it.startsWith("imported?") }?.let(fonts::add); node.children.forEach(::fontsIn) }
        scene.node.mapMediaUris { it.also(uris::add) }
        fontsIn(scene.node)
        var changed = false
        for (uri in uris) if (fresh(uri)) {
            val known = index.wired(uri)
            if (!known && synchronized(lock) { failed[uri]?.let { now() - it < 30_000 } == true }) continue
            val item = runCatching { index.indexMedia(uri, scene.media(uri), stage::openMedia) }.getOrNull()
            if (item == null || item.size > MEDIA_MAX) {
                val tell = synchronized(lock) { (failed.put(uri, now()) == null).also { revision++ } }
                if (tell) stage.unsent(scene.media(uri)?.filename?.ifEmpty { null } ?: uri.substringAfterLast('/'))
            } else if (!known) { synchronized(lock) { failed.remove(uri) }; changed = true }
            if (item != null) stage.folder(uri)?.let { folder ->
                val main = runCatching { File(java.net.URI(uri)).canonicalFile }.getOrNull()
                for (file in folder.listFiles().orEmpty().filter { it.isFile && it.canonicalFile != main }.take(64)) changed = extra("model", item.hash, file.name, file) || changed
            }
        }
        for (font in fonts) stage.font(font)?.let { changed = extra("font", "", font, it) || changed }
        if (changed) synchronized(lock) {
            revision++
            if (seal != null && extras.isNotEmpty()) say(if (host) 0 else 1, EXTRAS, deflate(JSONObject().put("list", JSONArray(extras.values.map { it.json() })).toString()))
        }
    }

    private fun extra(kind: String, owner: String, name: String, file: File): Boolean {
        val key = "$kind|$owner|$name"
        if (synchronized(lock) { key in extras }) return false
        val item = runCatching { index.indexMedia(file.toURI().toString().replaceFirst(Regex("^file:/+"), "file:///"), null, stage::openMedia) }.getOrNull()?.takeIf { it.size <= MEDIA_MAX } ?: return false
        synchronized(lock) { extras[key] = Extra(kind, owner, name, item) }
        return true
    }

    private fun extras(json: JSONObject) {
        val list = json.getJSONArray("list")
        for (i in 0 until minOf(list.length(), 400)) {
            val e = list.getJSONObject(i)
            val hash = e.getString("hash").lowercase()
            val owner = e.optString("for").lowercase()
            val name = e.getString("name")
            val kind = e.getString("kind")
            if (!HASH.matches(hash) || owner.isNotEmpty() && !HASH.matches(owner) || kind != "font" && kind != "model") continue
            if (kind == "model" && !plainName(name) || kind == "font" && stage.font(name) != null) continue
            val key = "$kind|$owner|$name"
            if (key in theirs || key in extras || theirs.size >= 2_000) continue
            val item = LiveMediaItem(hash, app.absentmotion.library.safeLiveFileName(name.substringAfterLast('=').take(80)), e.optLong("size"), "")
            theirs[key] = Extra(kind, owner, name, item)
            val have = index.localUri(hash)
            if (have != null) { runCatching { File(java.net.URI(have)) }.getOrNull()?.takeIf { it.isFile }?.let { stored[hash] = it; placed(hash) } }
            else if (hash !in wanted && hash !in checking && hash !in stored) wanted[hash] = Receiving(item, File(mediaDir, "room-$hash.part"))
        }
    }

    private fun plainName(name: String) = name.isNotEmpty() && name.length <= 200 && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() }

    private fun placed(hash: String) {
        val file = stored[hash] ?: return
        for (e in theirs.values) if (e.item.hash == hash) {
            if (e.kind == "font") { stage.addFont(e.name, file); preparedFor = null }
            else runCatching { File(mediaDir, "model-${e.owner.take(24)}").let { dir -> dir.mkdirs(); File(dir, e.name).takeIf { !it.exists() }?.let { file.copyTo(it) } } }
        }
    }

    fun prepare() { synchronized(lock) { if (finished || seal == null || mirror == null) null else local }?.let { if (it.node !== preparedFor || now() - preparedAt > 30_000) { preparedFor = it.node; preparedAt = now(); indexed(it) } } }

    private var preparedFor: XmlNode? = null
    private var preparedAt = 0L

    fun pump() { synchronized(lock) { if (!finished && seal != null) sendMedia() } }

    fun tick(media: Boolean = true) {
        synchronized(lock) {
            if (finished) return
            if (hostAway > 0 && now() - hostAway > HOST_WAIT) return finish(RoomEnd.Lost)
            if (sealBefore != null && now() - sealSwitch > 10_000) { sealBefore?.forget(); sealBefore = null }
            if (seal == null) return
            flush()
            if (now() - lastPush >= 90 || host && people.size < 2) pushEdits()
            cursorNext?.let { if (pipe.waiting < 64 * 1024 && now() - lastCursor >= 90) { say(0, CURSOR, it); cursorNext = null; lastCursor = now() } }
            if (media) sendMedia()
            askAgain()
            if (host && now() - lastState > 5_000 && people.size > 1 && pipe.waiting == 0L) { lastState = now(); say(0, CHECK, ByteBuffer.allocate(8).putLong(seq).array() + hash()) }
        }
    }

    private fun hash(): ByteArray {
        val m = mirror ?: return ByteArray(32)
        val next = IdentityHashMap<XmlNode, ByteArray>()
        val list = m.node.children.filter { it.name in Scene.LAYER_TAGS }.map { node -> (marks[node] ?: "${idOf(node)}|${node.toXml().length}|${node.hashCode()}\n".toByteArray()).also { next[node] = it } }
        marks = next
        return RoomCrypto.sha(*list.toTypedArray())
    }

    private fun pushEdits() {
        val scene = local ?: return
        val base = mirror ?: return
        if (scene.node === lastLocal && lastRevision == revision) return
        if (pipe.waiting > 4L shl 20) return
        lastPush = now()
        lastLocal = scene.node
        lastRevision = revision
        val next = wire(scene)
        val patch = computeScenePatch(base, seq, next, seq + 1, 0, true, 0)
        if (patch.sceneAttrsPut.isEmpty() && patch.sceneAttrsDel.isEmpty() && !patch.nonLayerChanged && patch.layersPut.isEmpty() && patch.layersRemove.isEmpty() && patch.layerOrder == base.layers.map { it.id }) return
        val moved = roomMoved(base, next)
        val known = base.layers.mapTo(HashSet()) { it.id }
        val shape = moved || patch.layersRemove.isNotEmpty() || patch.layersPut.keys.any { it !in known }
        mirror = next
        for (id in patch.layersPut.keys) mine[id] = now()
        val body = patch.toJson()
        if (host) { seq++; say(0, EDIT, deflate(JSONObject().put("seq", seq).put("by", 1).put("moved", moved).put("patch", body).also { if (shape) it.put("order", order()) }.toString())) }
        else { counter++; pending[counter] = Sent(patch.layersPut.keys + patch.layersRemove, shape); say(1, EDIT, deflate(JSONObject().put("n", counter).put("moved", moved).put("patch", body).toString())) }
    }

    private fun order() = JSONArray(mirror?.layers.orEmpty().map { it.id })

    private fun take(patch: ScenePatchData, skip: Set<Long>, moved: Boolean) {
        val base = mirror ?: return
        val known = base.layers.mapTo(HashSet()) { it.id }
        val merged = roomMerge(base, patch, patch.layersPut.keys - known, skip, moved)
        require(merged.node.children.size <= 40_000)
        mirror = merged
        ask(merged)
        val safe = patch.copy(
            layersPut = patch.layersPut.mapValues { (_, node) -> own(Scene(XmlNode("scene", emptyMap(), listOf(node)))).node.children.first().also { if (wiredAt == revision) wired[it] = node } },
            nonLayerNodes = if (patch.nonLayerChanged) own(Scene(XmlNode("scene", emptyMap(), patch.nonLayerNodes))).node.children else emptyList(),
        )
        val order = base.layers.map { it.id }
        val plain = patch.sceneAttrsPut.isEmpty() && patch.sceneAttrsDel.isEmpty() && !patch.nonLayerChanged && patch.layersRemove.isEmpty() && !moved && patch.layersPut.keys.all { it in known } && order.size == known.size
        if (plain) {
            val nodes = LinkedHashMap<Long, XmlNode>().also { it.putAll(safe.layersPut.filterKeys { id -> id !in skip }) }
            if (nodes.isEmpty()) return
            val swap = { from: Map<Long, XmlNode> -> { scene: Scene -> Scene(scene.node.copy(children = scene.node.children.map { if (it.name in Scene.LAYER_TAGS) from[idOf(it)] ?: it else it })) } }
            queue(Change(swap(nodes), nodes))
            local = local?.let(swap(LinkedHashMap(nodes)))
            return
        }
        queue(Change({ scene ->
            val here = scene.layers.mapTo(HashSet()) { it.id }
            roomMerge(scene, safe, safe.layersPut.keys - known - here, skip, moved)
        }, null))
        local = local?.let { scene -> roomMerge(scene, safe, safe.layersPut.keys - scene.layers.mapTo(HashSet()) { it.id }, skip, moved) }
    }

    private fun fromGuest(from: Int, json: JSONObject) {
        val patch = ScenePatchData.parse(json.getJSONObject("patch"))
        val moved = json.optBoolean("moved", false)
        pushEdits()
        val busy = patch.layersPut.keys.filterTo(HashSet()) { id -> mine[id]?.let { now() - it < 350 } == true && mirror?.layer(id) != null }
        val known = mirror?.layers.orEmpty().mapTo(HashSet()) { it.id }
        take(patch, busy, moved)
        seq++
        val shape = moved || patch.layersRemove.isNotEmpty() || patch.layersPut.keys.any { it !in known }
        say(0, EDIT, deflate(JSONObject().put("seq", seq).put("by", from).put("n", json.getLong("n")).put("moved", moved).put("patch", patch.toJson()).also { if (shape) it.put("order", order()) }.toString()))
        if (busy.isEmpty()) return
        val now = mirror ?: return
        val again = ScenePatchData(baseRev = seq, rev = seq + 1, gestureId = 0, finalEdit = true, controlSeq = 0, sceneAttrsPut = emptyMap(), sceneAttrsDel = emptyList(), nonLayerChanged = false, nonLayerNodes = emptyList(), layerOrder = now.layers.map { it.id }, layersPut = busy.mapNotNull { id -> now.layer(id)?.let { id to it.node } }.toMap(), layersRemove = emptyList())
        seq++
        say(0, EDIT, deflate(JSONObject().put("seq", seq).put("by", 1).put("moved", false).put("patch", again.toJson()).toString()))
    }

    private fun fromHost(json: JSONObject) {
        val next = json.getLong("seq")
        if (next <= seq) return
        if (next != seq + 1) { if (now() - resynced > 2_000) { resynced = now(); say(1, RESYNC, ByteArray(0)) }; return }
        seq = next
        pushEdits()
        if (json.getInt("by") == slot) pending.remove(json.getLong("n"))
        else take(ScenePatchData.parse(json.getJSONObject("patch")), pending.values.flatMapTo(HashSet()) { it.ids }, json.optBoolean("moved", false))
        val list = json.optJSONArray("order") ?: return
        if (pending.values.any { it.shape }) return
        val order = List(list.length()) { list.getLong(it) }
        val base = mirror ?: return
        val arranged = roomArrange(base, order)
        if (arranged.node !== base.node) mirror = arranged
        val now = local ?: return
        val shown = roomArrange(now, order)
        if (shown.node !== now.node) { local = shown; queue(Change({ roomArrange(it, order) }, null)) }
    }

    fun cursor(x: Float, y: Float, layer: Long) = synchronized(lock) { cursorNext = ByteBuffer.allocate(16).putFloat(x).putFloat(y).putLong(layer).array() }

    fun chat(raw: String): Boolean = synchronized(lock) {
        val text = filter(raw.take(CHAT_MAX)).trim()
        val at = now()
        while (chatTimes.isNotEmpty() && at - chatTimes.first() > 10_000) chatTimes.removeFirst()
        if (text.isEmpty() || seal == null || chatTimes.size >= 12) return false
        chatTimes.addLast(at)
        say(0, CHAT, text.toByteArray())
        stage.line(RoomLine(slot, myName, text, true))
        true
    }

    private fun ask(scene: Scene) {
        val uris = LinkedHashSet<String>()
        scene.node.mapMediaUris { it.also(uris::add) }
        for (uri in uris) {
            val (hash, name) = parseLiveMediaUri(uri) ?: continue
            if (index.localUri(hash) != null || hash in wanted || hash in checking || wanted.size >= 500) continue
            val size = scene.media(uri)?.size ?: 0L
            wanted[hash] = Receiving(LiveMediaItem(hash, name, size, scene.media(uri)?.type.orEmpty()), File(mediaDir, "room-$hash.part"))
        }
    }

    private fun askAgain() {
        val at = now()
        val live = wanted.values.count { it.asked > 0 && at - it.asked < 12_000 }
        for (next in wanted.values.filter { it.asked == 0L || at - it.asked >= 12_000 }.sortedBy { it.tries }.take(maxOf(0, 3 - live))) {
            next.asked = at
            next.tries++
            next.at = 0
            next.file.delete()
            say(0, WANT, next.item.hash.toByteArray())
        }
    }

    private fun want(from: Int, hash: String) {
        if (!HASH.matches(hash)) return
        if (!host && from != 1) return
        val item = index.item(hash)
        val uri = index.localUri(hash)
        if (item == null || uri == null) { if (hash in wanted || hash in checking) later.getOrPut(hash) { HashSet() } += from; return }
        if (item.size > MEDIA_MAX) return
        offering?.takeIf { it.slot == from && it.item.hash == hash }?.let { runCatching { it.input.close() }; offering = null }
        mediaFor.removeAll { it.first == from && it.second.hash == hash }
        if (mediaFor.size < 200) mediaFor.addLast(Triple(from, item, uri))
    }

    private fun sendMedia() {
        var rounds = 0
        while (pipe.waiting < 1L shl 20 && rounds++ < 2) {
            val now = offering ?: mediaFor.removeFirstOrNull()?.let { (to, item, uri) -> stage.openMedia(uri)?.let { Offering(to, item, it) } }?.also { offering = it } ?: return
            val buffer = ByteArray(PART - 64)
            var got = 0
            while (got < buffer.size) { val n = now.input.read(buffer, got, buffer.size - got); if (n < 0) break; got += n }
            val head = ByteBuffer.allocate(48).put(hexBytes(now.item.hash)).putLong(now.at).putLong(now.item.size).array()
            say(now.slot, CHUNK, head + buffer.copyOf(got))
            now.at += got
            if (got < buffer.size || now.at >= now.item.size) { runCatching { now.input.close() }; offering = null }
        }
    }

    private fun chunk(body: ByteArray) {
        if (body.size < 48) return
        val head = ByteBuffer.wrap(body)
        val hash = ByteArray(32).also(head::get).joinToString("") { "%02x".format(it) }
        val at = head.long
        val size = head.long
        val want = wanted[hash] ?: return
        if (at != want.at || size !in 0..MEDIA_MAX || at + body.size - 48 > size) return
        if (at == 0L && mediaDir.apply { mkdirs() }.usableSpace < size + (64L shl 20)) return finish(RoomEnd.Busy)
        RandomAccessFile(want.file, "rw").use { f -> if (at == 0L) f.setLength(0); f.seek(at); f.write(body, 48, body.size - 48) }
        want.at += body.size - 48
        want.asked = now()
        stage.media(want.at, size)
        if (want.at < size) return
        wanted.remove(hash)
        checking += hash
        val done = File(mediaDir, liveMediaFileName(hash, want.item.name))
        stage.verify({
            val good = app.absentmotion.library.sha256File(want.file).first == hash
            if (good && !want.file.renameTo(done)) want.file.copyTo(done, true)
            want.file.delete()
            good
        }) { good -> arrived(hash, want.item, size, done, good) }
    }

    private fun arrived(hash: String, item: LiveMediaItem, size: Long, done: File, good: Boolean): Unit = synchronized(lock) {
        checking -= hash
        if (finished || !good) return
        stored[hash] = done
        placed(hash)
        ready(hash, item, size)
        for (owner in theirs.values.filter { it.kind == "model" && it.item.hash == hash }.map { it.owner }.toSet()) if (owner != hash) held[owner]?.let { (main, bytes) -> ready(owner, main, bytes) }
        if (wanted.isEmpty()) stage.media(0, 0)
    }

    private val held = HashMap<String, Pair<LiveMediaItem, Long>>()

    private fun ready(hash: String, item: LiveMediaItem, size: Long) {
        var file = stored[hash] ?: return
        val parts = theirs.values.filter { it.kind == "model" && it.owner == hash }
        if (parts.any { it.item.hash !in stored }) { held[hash] = item to size; return }
        held.remove(hash)
        if (parts.isNotEmpty() || item.name.substringAfterLast('.').lowercase() in MODELS) {
            val dir = File(mediaDir, "model-${hash.take(24)}").also { it.mkdirs() }
            val inside = File(dir, file.name)
            if (!inside.exists()) file.copyTo(inside)
            file = inside
        }
        index.registerLocal(file.toURI().toString().replaceFirst(Regex("^file:/+"), "file:///"), LiveMediaItem(hash, item.name, size, item.mime))
        revision++
        preparedFor = null
        queue(Change({ scene -> index.fromWireScene(wireLinks(scene)) }, null))
        local = local?.let { index.fromWireScene(wireLinks(it)) }
        later.remove(hash)?.forEach { want(it, hash) }
    }

    private fun wireLinks(scene: Scene): Scene = Scene(scene.node.mapMediaUris { uri -> uri.removePrefix(MediaAccess.BLOCKED).takeIf { it.startsWith(LiveLinkMediaScheme) } ?: uri })

    fun end(): Unit = synchronized(lock) {
        if (finished) return
        if (host) { say(0, BYE, ByteArray(0)); pipe.order("""{"t":"end"}""") }
        finish(RoomEnd.Left)
    }

    fun finish(why: RoomEnd): Unit = synchronized(lock) {
        if (finished) return
        finished = true
        seal?.forget()
        seal = null
        sealBefore?.forget()
        sealBefore = null
        people.clear()
        knocks.clear()
        parts.clear()
        pending.clear()
        unapplied.clear()
        extras.clear()
        theirs.clear()
        later.clear()
        sentAs.clear()
        stored.clear()
        held.clear()
        wired.clear()
        marks.clear()
        lastLocal = null
        preparedFor = null
        chatTimes.clear()
        wanted.values.forEach { it.file.delete() }
        wanted.clear()
        mediaFor.clear()
        offering?.let { runCatching { it.input.close() } }
        offering = null
        cursorNext = null
        mirror = null
        local = null
        code.joinKey.fill(0)
        runCatching { pipe.close() }
        stage.ended(why)
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
    private fun hexBytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    companion object {
        private const val KNOCK = 1
        private const val WELCOME = 2
        private const val SEALED = 3
        private const val STATE = 1
        private const val EDIT = 2
        private const val CURSOR = 3
        private const val CHAT = 4
        private const val RESYNC = 5
        private const val CHECK = 6
        private const val WANT = 7
        private const val CHUNK = 8
        private const val BYE = 9
        private const val EXTRAS = 10
        private val MODELS = setOf("glb", "gltf", "obj", "fbx", "stl", "dae")
        private val HASH = Regex("[0-9a-f]{64}")
        private const val PART = 240 * 1024
        private const val MAX_PARTS = 160
        private const val PLAIN_MAX = 48 shl 20
        private const val NAME = 24
        const val CHAT_MAX = 500
        const val MEDIA_MAX = 500L shl 20
        private const val HOST_WAIT = 60_000L

        fun deflate(text: String): ByteArray {
            val packer = Deflater(6)
            packer.setInput(text.toByteArray())
            packer.finish()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            while (!packer.finished()) out.write(buffer, 0, packer.deflate(buffer))
            packer.end()
            return out.toByteArray()
        }

        fun inflate(body: ByteArray): String {
            val opener = Inflater()
            try {
                opener.setInput(body)
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                while (!opener.finished()) {
                    val n = opener.inflate(buffer)
                    if (n == 0 && (opener.needsInput() || opener.needsDictionary())) throw java.io.IOException("damaged")
                    out.write(buffer, 0, n)
                    if (out.size() > PLAIN_MAX) throw java.io.IOException("too big")
                }
                return out.toString("UTF-8")
            } finally { opener.end() }
        }
    }
}
