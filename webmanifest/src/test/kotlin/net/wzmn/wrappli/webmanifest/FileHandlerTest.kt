package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileHandlerTest {
    /** As www.photopea.com has it (shortened), with entries that must be dropped. */
    private val m = WebManifestParser.parse(
        """{"start_url":"/","launch_handler":{"client_mode":"focus-existing"},"file_handlers":[
          {"action":"/","accept":{"image/psd":[".psd"]}},
          {"action":"/","accept":{"image/jpeg":[".JPEG",".jpg"],"text/*":".txt"}},
          {"action":"https://evil.example/","accept":{"image/png":[".png"]}},
          {"action":"/","accept":{"nonsense":[".x"],"image/xcf":["xcf",".xcf",".a/b"]}}]}""",
        "https://www.photopea.com/manifest.json", "https://www.photopea.com/",
    ).fileHandlers

    @Test fun reads() {
        assertEquals(listOf("psd", "jpeg", "txt", "xcf"), m.map { it.key })
        assertEquals(listOf("jpeg", "jpg"), m[1].exts)
        assertEquals(listOf("xcf"), m[3].exts)
        assertTrue(m.all { it.action == "https://www.photopea.com/" && it.keepsPage })
        assertEquals(m, FileHandler.fromJson(Json.parseObject(Json.write(mapOf("x" to FileHandler.toJson(m))))["x"]))
    }

    @Test fun androidTypes() {
        val typeOf = { e: String -> mapOf("jpeg" to "image/jpeg", "jpg" to "image/jpeg", "psd" to "image/vnd.adobe.photoshop")[e] }
        assertEquals(setOf("image/jpeg"), m[1].androidTypes(typeOf))
        assertTrue("image/vnd.adobe.photoshop" in m[0].androidTypes(typeOf) && FileHandler.ANY_FILE !in m[0].androidTypes(typeOf))
        assertEquals(setOf("image/xcf", FileHandler.ANY_FILE), m[3].androidTypes(typeOf))
    }

    @Test fun picks() {
        assertEquals("psd", FileHandler.of(m, "Art.PSD", FileHandler.ANY_FILE)?.key)
        assertEquals("psd", FileHandler.of(m, null, "image/x-photoshop")?.key)
        assertEquals("jpeg", FileHandler.of(m, "IMG_1", "image/jpeg")?.key)
        assertEquals("txt", FileHandler.of(m, "notes", "text/plain; charset=utf-8")?.key)
        assertEquals(null, FileHandler.of(m, "a.zip", FileHandler.ANY_FILE))
    }
}
