package bg.broshuri.mama

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateInfoTest {
    private fun rel(tag: String, body: String = "", asset: String = "Broshuri-Mama.apk", pre: Boolean = false) = """
        {"tag_name":"$tag","name":"Брошури мама","draft":false,"prerelease":$pre,"body":"$body",
         "assets":[{"name":"$asset","size":1300000,
           "browser_download_url":"https://github.com/TomasBelchev/broshuri-mama/releases/download/$tag/$asset"}]}
    """.trimIndent()

    @Test
    fun compareNames() {
        assertTrue(UpdateInfo.compareNames("4.1", "4.0") > 0)
        assertTrue(UpdateInfo.compareNames("4.10", "4.9") > 0)
        assertTrue(UpdateInfo.compareNames("5", "4.9") > 0)
        assertEquals(0, UpdateInfo.compareNames("4.0", "4"))
        assertTrue(UpdateInfo.compareNames("3.0", "4.0") < 0)
    }

    @Test
    fun parseAndCompare() {
        val u = UpdateInfo.parse(rel("v4.1", "Нови неща.\\nversionCode: 5"))!!
        assertEquals("4.1", u.versionName); assertEquals(5, u.versionCode); assertEquals(1300000L, u.sizeBytes)
        assertTrue(u.apkUrl.endsWith("/v4.1/Broshuri-Mama.apk"))
        assertTrue(u.isNewerThan(4, "4.0"))
        assertFalse(u.isNewerThan(5, "4.1"))
        // без versionCode - по името от тага
        val t = UpdateInfo.parse(rel("v4.0"))!!
        assertFalse(t.isNewerThan(4, "4.0"))
        assertTrue(t.isNewerThan(3, "3.0"))
        // по-старо издание никога не е „ново“
        assertFalse(UpdateInfo.parse(rel("v3.0"))!!.isNewerThan(4, "4.0"))
        // без APK или предварително издание - нищо
        assertNull(UpdateInfo.parse(rel("v9.0", asset = "notes.txt")))
        assertNull(UpdateInfo.parse(rel("v9.0", pre = true)))
        // запис/четене в настройките
        assertEquals(u, UpdateInfo.decode(u.encode()))
        assertNull(UpdateInfo.decode(null))
    }
}
