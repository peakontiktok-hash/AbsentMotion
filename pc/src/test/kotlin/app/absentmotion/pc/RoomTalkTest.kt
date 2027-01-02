package app.absentmotion.pc

import app.absentmotion.editor.EditHistory
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.formatColor
import app.absentmotion.model.mapMediaUris
import app.absentmotion.room.RoomCode
import app.absentmotion.room.RoomCursor
import app.absentmotion.room.RoomEnd
import app.absentmotion.room.RoomKnock
import app.absentmotion.room.RoomLine
import app.absentmotion.room.RoomPerson
import app.absentmotion.room.RoomPipe
import app.absentmotion.room.RoomStage
import app.absentmotion.room.RoomTalk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URI
import kotlin.random.Random

class RoomTalkTest {
    private val code = RoomCode.make("absent.example.workers.dev")!!
    private var clock = 1_000_000L
    private val wire = ArrayList<ByteArray>()

    private inner class Relay {
        val people = LinkedHashMap<Int, Member>()
        val mail = ArrayDeque<() -> Unit>()

        fun add(member: Member, slot: Int) {
            people[slot] = member
            member.talk.pipe = object : RoomPipe {
                override val waiting = 0L
                override fun send(to: Int, body: ByteArray): Boolean { wire += body; people.filter { it.key != slot && (to == 0 || to == it.key) }.values.forEach { m -> mail.addLast { m.talk.data(slot, body) } }; return true }
                override fun order(text: String): Boolean { Regex("\"id\":(\\d+)").find(text)?.let { out(it.groupValues[1].toInt()) }; return true }
                override fun close() { out(slot) }
            }
            mail.addLast { member.talk.text("""{"t":"hi","you":$slot,"here":[]}""") }
            people.filter { it.key != slot }.values.forEach { m -> mail.addLast { m.talk.text("""{"t":"in","id":$slot}""") } }
        }

        fun out(slot: Int) { if (people.remove(slot) != null) people.values.forEach { m -> mail.addLast { m.talk.text("""{"t":"out","id":$slot}""") } } }

        fun run(rounds: Int = 6) = repeat(rounds) { clock += 60; people.values.toList().forEach { it.talk.prepare(); it.talk.tick() }; while (mail.isNotEmpty()) mail.removeFirst()() }
    }

    private inner class Member(host: Boolean, name: String, val relay: Relay, val dir: File, useCode: RoomCode = code) : RoomStage {
        var root = Scene.create("", 100, 100, 30, 0)
        val history = EditHistory({ root }) { next, _ -> root = next; if (!merging) talk.changed(next) }
        var merging = false
        val lines = ArrayList<RoomLine>()
        val knocks = ArrayList<RoomKnock>()
        var people: List<RoomPerson> = emptyList()
        var cursor: RoomCursor? = null
        var end: RoomEnd? = null
        var check = ""
        var started = false
        val talk: RoomTalk by lazy { RoomTalk(host, useCode, name, dir, this, { it.replace("badword", "*******") }, { clock }) }

        override fun merge(change: (Scene) -> Scene) { merging = true; try { history.relink(change) } finally { merging = false } }
        override fun start(scene: Scene, title: String, keep: Boolean) { root = scene; started = true }
        override fun openMedia(uri: String) = runCatching { File(URI(uri)).inputStream() }.getOrNull()
        override fun people(list: List<RoomPerson>) { people = list }
        override fun knock(knock: RoomKnock) { knocks += knock }
        override fun waiting(check: String) { this.check = check }
        override fun cursor(cursor: RoomCursor) { this.cursor = cursor }
        override fun line(line: RoomLine) { lines += line }
        override fun ended(why: RoomEnd) { end = why }
        val fonts = HashMap<String, File>()
        val lost = ArrayList<String>()
        override fun font(name: String): File? = fonts[name]
        override fun addFont(name: String, file: File) { fonts[name] = file }
        override fun folder(uri: String): File? = File(URI(uri)).parentFile.takeIf { it.name.startsWith("model-") }
        override fun unsent(name: String) { lost += name }
        fun order() = root.layers.map { it.id }
        fun edit(change: (Scene) -> Scene) = history.edit(null, change(root))
        fun colors() = root.layers.associate { it.id to it.node.child("fillColor")?.get("value") }
        fun plain() = root.node.children.filter { it.name in Scene.LAYER_TAGS }.map { it.toXml() }
    }

    private fun tint(id: Long, color: Int) = { s: Scene -> s.update(id) { it.withFill("color", color) } }

    private fun scene(extra: String = "") = Scene.parse("""<scene title="Shared" width="400" height="400" fps="30" totalTime="4000" bgcolor="#ff000000">$extra<shape id="1" label="One" startTime="0" endTime="4000" fillType="color" s=".rect"><fillColor value="#ff111111"/></shape><shape id="2" label="Two" startTime="0" endTime="4000" fillType="color" s=".rect"><fillColor value="#ff222222"/></shape><shape id="3" label="Three" startTime="0" endTime="4000" fillType="color" s=".rect"><fillColor value="#ff333333"/></shape></scene>""")

    private fun folder(name: String) = File("build/room-$name").also { it.deleteRecursively(); it.mkdirs() }

    private fun room(vararg names: String, scene: Scene = scene()): Pair<Relay, List<Member>> {
        val relay = Relay()
        val host = Member(true, "Amr", relay, folder("host"))
        host.root = scene
        host.talk.startHost(scene)
        relay.add(host, 1)
        relay.run()
        val rest = names.mapIndexed { i, n ->
            val guest = Member(false, n, relay, folder("guest$i"))
            relay.add(guest, i + 2)
            relay.run()
            assertEquals(guest.check, host.knocks.last().check)
            assertFalse(guest.started)
            host.talk.answer(i + 2, true)
            relay.run()
            assertTrue(guest.started)
            guest
        }
        return relay to listOf(host) + rest
    }

    @Test fun everyoneSeesEditsAndNobodyLosesWork() {
        val (relay, all) = room("Lina", "Sam")
        val (host, lina, sam) = all
        assertEquals(host.plain(), lina.plain())
        host.edit(tint(1, 0xFFAA0000.toInt()))
        lina.edit(tint(2, 0xFF00AA00.toInt()))
        sam.edit(tint(3, 0xFF0000AA.toInt()))
        relay.run()
        for (m in all) assertEquals(listOf("#ffaa0000", "#ff00aa00", "#ff0000aa"), m.colors().values.toList())
        lina.edit { it.add(Layer(it.layers.first().node.with("id", "77").with("label", "New"))) }
        sam.edit { it.remove(3) }
        relay.run()
        for (m in all) assertEquals(setOf(1L, 2L, 77L), m.colors().keys)
        host.edit(tint(1, 0xFF010101.toInt())); lina.edit(tint(1, 0xFF020202.toInt())); sam.edit(tint(1, 0xFF030303.toInt()))
        relay.run()
        assertEquals(1, all.map { it.plain() }.toSet().size)
        val random = Random(4)
        repeat(300) { i ->
            val who = all[random.nextInt(3)]
            val ids = who.root.layers.map { it.id }
            when (random.nextInt(5)) {
                0 -> who.edit { s -> s.add(Layer(s.layers.first().node.with("id", "${1000 + i}"))) }
                1 -> if (ids.size > 2) who.edit { it.remove(ids[random.nextInt(ids.size)]) }
                2 -> who.edit { it.reorder(ids[random.nextInt(ids.size)], random.nextInt(ids.size)) }
                else -> who.edit(tint(ids[random.nextInt(ids.size)], random.nextInt() or 0xFF000000.toInt()))
            }
            if (random.nextInt(3) == 0) relay.run(1)
        }
        relay.run(12)
        assertEquals(host.plain(), lina.plain())
        assertEquals(host.plain(), sam.plain())
    }

    @Test fun undoOnlyTakesBackYourOwnWork() {
        val (relay, all) = room("Lina")
        val (host, lina) = all
        host.edit(tint(1, 0xFFAA0000.toInt()))
        relay.run()
        lina.edit(tint(2, 0xFF00AA00.toInt()))
        relay.run()
        host.history.undo()
        relay.run()
        for (m in all) { assertEquals("#ff111111", m.colors()[1L]); assertEquals("#ff00aa00", m.colors()[2L]) }
    }

    @Test fun chatIsFilteredAndWipedAndTheServerSeesNothing() {
        val (relay, all) = room("Lina")
        val (host, lina) = all
        assertTrue(lina.talk.chat("hello SECRETWORD badword"))
        host.talk.cursor(0.25f, 0.5f, 2)
        relay.run()
        assertEquals("hello SECRETWORD *******", host.lines.single().text)
        assertEquals("Lina", host.lines.single().name)
        assertEquals(0.25f, lina.cursor!!.x)
        val sent = wire.map { String(it, Charsets.ISO_8859_1) }
        for (word in listOf("SECRETWORD", "Lina", "Amr", "Shared", "fillColor", "scene")) assertTrue(word, sent.none { word in it })
        var said = 0
        repeat(40) { if (lina.talk.chat("spam $it")) said++ }
        assertTrue("$said", said <= 12)
        host.talk.end()
        relay.run()
        assertEquals(RoomEnd.Ended, lina.end)
        assertFalse(lina.talk.chat("still there?"))
    }

    @Test fun strangersAndRemovedPeopleGetNothing() {
        val (relay, all) = room("Lina", "Sam")
        val (host, lina, sam) = all
        val wrong = Member(false, "Spy", relay, folder("spy"), RoomCode.make("absent.example.workers.dev")!!)
        relay.add(wrong, 4)
        relay.run()
        assertEquals(2, host.knocks.size)
        val patient = Member(false, "Waiting", relay, folder("waiting"))
        relay.add(patient, 5)
        host.talk.chat("not for the door")
        host.edit(tint(1, 0xFF123456.toInt()))
        relay.run()
        assertFalse(patient.started)
        assertTrue(patient.lines.isEmpty() && wrong.lines.isEmpty())
        host.talk.answer(5, false)
        relay.run()
        assertFalse(patient.started)
        val before = sam.plain()
        host.talk.kick(3)
        relay.run()
        relay.people[3] = sam
        host.edit(tint(2, 0xFF654321.toInt()))
        host.talk.chat("sam is gone")
        relay.run()
        assertEquals("#ff654321", lina.colors()[2L])
        assertEquals(before, sam.plain())
        assertTrue(sam.lines.none { "gone" in it.text })
        sam.edit(tint(1, 0xFFFF0000.toInt()))
        clock += 11_000
        relay.run()
        assertNotEquals("#ffff0000", host.colors()[1L])
    }

    @Test fun oldOrChangedMessagesAreIgnored() {
        val (relay, all) = room("Lina")
        val (host, lina) = all
        wire.clear()
        host.edit(tint(1, 0xFF0A0B0C.toInt()))
        relay.run()
        val message = wire.first { it[0].toInt() == 3 }
        host.edit(tint(1, 0xFF0D0E0F.toInt()))
        relay.run()
        lina.talk.data(1, message)
        for (i in message.indices step 7) lina.talk.data(1, message.copyOf().also { it[i] = (it[i] + 1).toByte() })
        val random = Random(9)
        repeat(300) { lina.talk.data(random.nextInt(9), random.nextBytes(random.nextInt(1, 400))); host.talk.data(random.nextInt(9), random.nextBytes(random.nextInt(1, 400)).also { b -> b[0] = random.nextInt(4).toByte() }) }
        relay.run()
        assertEquals("#ff0d0e0f", lina.colors()[1L])
        assertNull(lina.end)
        assertNull(host.end)
    }

    @Test fun picturesTravelAndPathsStayPrivate() {
        val file = File(folder("source"), "my holiday.png").also { it.writeBytes(Random(3).nextBytes(700_001)) }
        val uri = file.toURI().toString().replaceFirst(Regex("^file:/+"), "file:///")
        val start = scene("""<media uri="$uri" width="10" height="10" type="image/png" filename="my holiday.png" size="700001"/>""").update(1) { it.copy(node = it.node.with("fillImage", uri)) }
        val (relay, all) = room("Lina", scene = start)
        val (host, lina) = all
        clock += 13_000
        relay.run(12)
        val got = ArrayList<String>()
        lina.root.node.mapMediaUris { it.also(got::add) }
        val local = got.first { it.startsWith("file:") }
        assertTrue(local, File(URI(local)).readBytes().contentEquals(file.readBytes()))
        assertTrue(local.contains("room-guest0"))
        assertTrue(got.toString(), got.none { "room-source" in it })
        lina.edit(tint(2, 0xFF777777.toInt()))
        relay.run()
        val hostUris = ArrayList<String>()
        host.root.node.mapMediaUris { it.also(hostUris::add) }
        assertTrue(hostUris.toString(), hostUris.all { it == uri })
        assertEquals("#ff777777", host.colors()[2L])
    }

    @Test fun layersStayStillWhilePeopleWorkTogether() {
        val (relay, all) = room("Lina", "Sam")
        val (host, lina, sam) = all
        relay.run(10)
        wire.clear()
        relay.run(10)
        assertTrue("${wire.size}", wire.isEmpty())
        val seen = ArrayList<List<Long>>()
        host.edit { it.reorder(1, 2) }
        repeat(20) { i ->
            lina.edit(tint(2, 0xFF000100.toInt() + i))
            sam.edit(tint(3, 0xFF000200.toInt() + i))
            relay.run(1)
            for (m in all) seen += m.order()
        }
        relay.run()
        assertEquals(listOf(2L, 3L, 1L), host.order())
        for (m in all) assertEquals(host.plain(), m.plain())
        assertTrue(seen.toString(), seen.dropWhile { it == listOf(1L, 2L, 3L) || it == listOf(2L, 3L, 1L) }.isEmpty())
        val flips = all.indices.sumOf { who -> seen.filterIndexed { i, _ -> i % 3 == who }.zipWithNext().count { (a, b) -> a != b } }
        assertTrue("$flips", flips <= 3)
        repeat(6) { i -> host.edit(tint(1, 0xFF0A0000.toInt() + i)); lina.edit(tint(1, 0xFF0B0000.toInt() + i)); relay.run(1) }
        relay.run()
        assertEquals(host.plain(), lina.plain())
        assertEquals(host.plain(), sam.plain())
    }

    private fun address(file: File) = file.toURI().toString().replaceFirst(Regex("^file:/+"), "file:///")

    @Test fun fontsModelTexturesAndLaterFilesTravelToo() {
        val from = folder("extras")
        val font = File(from, "Mine.otf").also { it.writeBytes(Random(5).nextBytes(40_000)) }
        val dir = File(from, "model-car").also { it.mkdirs() }
        val model = File(dir, "car.gltf").also { it.writeBytes(Random(6).nextBytes(9_000)) }
        File(dir, "paint.png").writeBytes(Random(7).nextBytes(300_000))
        val gone = address(File(from, "gone.mp4"))
        val (relay, all) = room("Lina", "Sam")
        val (host, lina, sam) = all
        lina.fonts["imported?name=Mine.otf"] = font
        lina.edit { s -> Scene(s.node.copy(children = s.node.children + app.absentmotion.model.XmlNode("text", mapOf("id" to "50", "label" to "Words", "startTime" to "0", "endTime" to "4000", "font" to "imported?name=Mine.otf")))) }
        lina.edit { s -> s.update(1) { it.copy(node = it.node.with("fillVideo", gone)) } }
        relay.run()
        lina.edit { s -> Scene(s.node.copy(children = s.node.children + app.absentmotion.model.XmlNode("model", mapOf("id" to "51", "label" to "Car", "startTime" to "0", "endTime" to "4000", "src" to address(model)), listOf(app.absentmotion.model.XmlNode("material", mapOf("index" to "0", "picture" to "paint.png")))))) }
        repeat(6) { clock += 13_000; relay.run(8) }
        for (m in listOf(host, sam)) {
            assertTrue(m.fonts.getValue("imported?name=Mine.otf").readBytes().contentEquals(font.readBytes()))
            val src = m.root.layer(51)!!.node["src"]!!
            assertTrue(src, src.startsWith("file:"))
            val here = File(URI(src))
            assertTrue(here.readBytes().contentEquals(model.readBytes()))
            assertTrue(File(here.parentFile, "paint.png").readBytes().contentEquals(File(dir, "paint.png").readBytes()))
        }
        assertEquals(listOf("gone.mp4"), lina.lost)
        sam.edit { s -> s.update(1) { it.copy(node = it.node.with("label", "Renamed")) } }
        relay.run()
        assertEquals(gone, lina.root.layer(1)!!.node["fillVideo"])
        assertEquals("Renamed", lina.root.layer(1)!!.label)
    }

    @Test fun guestsLeaveWhenTheHostStaysAway() {
        val (relay, all) = room("Lina")
        relay.out(1)
        relay.run()
        assertNull(all[1].end)
        clock += 61_000
        relay.run()
        assertEquals(RoomEnd.Lost, all[1].end)
        assertTrue(formatColor(0).isNotEmpty())
    }
}
