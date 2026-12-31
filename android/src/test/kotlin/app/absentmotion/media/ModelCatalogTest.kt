package app.absentmotion.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {
    private val store = "https://s3.us-east-005.backblazeb2.com/icosa-gallery/poly"

    private fun asset(id: String, name: String, root: String, extra: String = "", licence: String = "CREATIVE_COMMONS_BY", format: String = "GLTF2") = """{"assetId":"$id","displayName":"$name","authorName":"Google","license":"$licence","licenseVersion":"3.0",
        "triangleCount":2232,"thumbnail":{"url":"$store/$id/thumbnail.png"},"formats":[
        {"formatType":"GLTF1","root":{"relativePath":"old.gltf","url":"$store/$id/old.gltf"},"resources":[]},
        {"formatType":"$format","isPreferredForGalleryViewer":true,"root":{"relativePath":"$root","url":"$store/$id/$root"},"resources":[$extra]}]}"""

    @Test fun aSearchAsksOnlyForModelsTheAppCanRead() {
        assertEquals("https://api.icosa.gallery/v1/assets?keywords=police+car&format=GLTF2&license=REMIXABLE&triangleCountMax=50000&orderBy=BEST&pageSize=30&pageToken=2", catalogUrl("  police   car ", 2))
        assertFalse("keywords" in catalogUrl(" ", 1))
    }

    @Test fun aModelKeepsItsFilesItsPictureAndItsCredit() {
        val part = """{"relativePath":"1396 Police Car.bin","url":"$store/a/1396 Police Car.bin"}"""
        val page = parseCatalog("""{"assets":[${asset("a", "Police car", "1396 Police Car.gltf", part)}],"nextPageToken":"2","totalSize":912}""")
        val model = page.items.single()
        assertTrue(page.more)
        assertEquals("Google, CC BY 3.0", model.credit)
        assertEquals(listOf("1396 Police Car.gltf", "1396 Police Car.bin"), model.files.map { it.name })
        assertEquals("$store/a/1396%20Police%20Car.gltf", model.files[0].url)
        assertEquals("$store/a/thumbnail.png", model.picture)
        assertEquals("Police car (Google, CC BY 3.0)", catalogModelName(model))
    }

    @Test fun modelsFromElsewhereWithoutALicenceOrInOtherFormatsAreLeftOut() {
        val outside = """{"relativePath":"a.bin","url":"https://example.com/icosa-gallery/a.bin"}"""
        val climb = """{"relativePath":"a.bin","url":"$store/../../a.bin"}"""
        val page = parseCatalog("""{"assets":[${asset("a", "A", "a.gltf", outside)},${asset("b", "B", "b.gltf", climb)},${asset("c", "C", "c.gltf", licence = "ALL_RIGHTS_RESERVED")},${asset("d", "D", "d.fbx", format = "FBX")},{"assetId":"e"},${asset("f", "F", "f é%20.glb", licence = "CREATIVE_COMMONS_0", format = "GLB")}],"nextPageToken":null}""")
        assertEquals(listOf("f"), page.items.map { it.id })
        assertEquals("CC0", page.items[0].licence)
        assertEquals("$store/f/f%20%C3%A9%20.glb", page.items[0].files.single().url)
        assertFalse(page.more)
    }
}
