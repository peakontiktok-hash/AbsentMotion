package app.absentmotion.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class WebImportTest {
    private fun sound(path: String, name: String) = """<div class="instant"><div class="circle small-button-background"></div>
        <button class="small-button" onclick="play('$path', 'loader-81126', 'vine-boom-sound-70972')"></button><a href="/en/instant/vine-boom-sound-70972/" class="instant-link link-secondary">$name</a></div>"""

    @Test fun aSoundSearchReadsTheNamesAndTheFiles() {
        val page = parseSounds("<html>" + sound("/media/sounds/vine-boom.mp3", "VINE BOOM &amp; more") + sound("/media/sounds/../../secret.mp3", "bad") + sound("https://example.com/a.mp3", "outside") + "</html>")
        assertEquals(listOf("VINE BOOM & more"), page.items.map { it.name })
        assertEquals("https://www.myinstants.com/media/sounds/vine-boom.mp3", page.items[0].url)
        assertFalse(page.more)
        assertTrue(parseSounds((1..36).joinToString("") { sound("/media/sounds/$it.mp3", "$it") }).more)
        assertEquals("https://www.myinstants.com/en/search/?name=vine+boom&page=2", soundSearchUrl(" vine   boom ", 2))
        assertEquals("https://www.myinstants.com/en/index/us/?page=1", soundSearchUrl(" ", 1))
    }

    @Test fun pinLinksAreRecognised() {
        assertTrue(isPinLink("https://pin.it/3xYzAbc"))
        assertTrue(isPinLink("look at this https://www.pinterest.com/pin/1234567890/ nice"))
        assertTrue(isPinLink("br.pinterest.com/pin/some-title--1234567890/"))
        assertFalse(isPinLink("https://example.com/pin/1234567890/"))
        assertFalse(isPinLink("https://pinterest.com.example.com/pin/1234567890/"))
        assertFalse(isPinLink("pin art"))
        assertEquals("1234567890", pinIdIn(URI("https://www.pinterest.co.uk/pin/some-title--1234567890/sent/?x=1")))
        assertNull(pinIdIn(URI("https://www.pinterest.com/user/board/")))
    }

    @Test fun aPinGivesItsBestPictureAndItsVideos() {
        val stream = "https://v1.pinimg.com/videos/iht/hls/aa/bb/cc/0123456789abcdef0123456789abcdef.m3u8"
        val page = parsePins("""{"resource_response":{"bookmark":"next","data":{"results":[
            {"id":"1","grid_title":"Cat","images":{"474x":{"url":"https://i.pinimg.com/474x/a.jpg"},"orig":{"url":"https://i.pinimg.com/originals/a.png"}},"pinner":{"full_name":"Ann"}},
            {"id":"2","images":{"orig":{"url":"https://i.pinimg.com/originals/b.jpg"}},"story_pin_data":{"pages":[{"blocks":[{"video":{"video_list":{"V_HLSV4":{"url":"$stream","width":720}}}}]}]}},
            {"id":"3","images":{"orig":{"url":"https://i.pinimg.com/originals/c.jpg"}},"videos":{"video_list":{"V_HLSV4":{"url":"$stream"},"V_720P":{"url":"https://v1.pinimg.com/videos/mc/720p/x.mp4","width":720,"height":1280}}}},
            {"id":"4","images":{"orig":{"url":"https://example.com/d.jpg"}}}]}}}""")
        assertEquals(listOf("1", "2", "3"), page.items.map { it.id })
        assertEquals("next", page.next)
        assertEquals("https://i.pinimg.com/originals/a.png", page.items[0].image)
        assertEquals("https://i.pinimg.com/474x/a.jpg", page.items[0].picture)
        assertEquals("Ann", page.items[0].author)
        assertFalse(page.items[0].video)
        assertEquals("https://v1.pinimg.com/videos/iht/720p/aa/bb/cc/0123456789abcdef0123456789abcdef.mp4", page.items[1].videos[0])
        assertEquals("https://v1.pinimg.com/videos/mc/720p/x.mp4", page.items[2].videos[0])
        assertNull(parsePins("""{"resource_response":{"bookmark":"-end-","data":{"results":[]}}}""").next)
    }

    @Test fun aPictureTheAppCannotReadHasLargeOtherVersions() {
        assertEquals(listOf("https://i.pinimg.com/originals/a/b.heic", "https://i.pinimg.com/originals/a/b.jpg", "https://i.pinimg.com/1200x/a/b.jpg", "https://i.pinimg.com/736x/a/b.jpg", "https://i.pinimg.com/564x/a/b.jpg"),
            pinPictureFiles("https://i.pinimg.com/originals/a/b.heic"))
        assertEquals("https://i.pinimg.com/originals/a/b.png", pinPictureFiles("https://i.pinimg.com/originals/a/b.png")[0])
    }

    @Test fun downloadsAreNamedAndRecognised() {
        assertEquals("a b c", webFileName(" a/b:c ", "x"))
        assertEquals("x", webFileName("...", "x"))
        assertEquals("png", pictureKind(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0, 0)))
        assertEquals("jpg", pictureKind(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0)))
        assertNull(pictureKind("<html>".toByteArray()))
    }
}
