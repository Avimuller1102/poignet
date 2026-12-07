package fr.poignet.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleasesTest {
    @Test
    fun parsesGithubRelease() {
        val json = """{"tag_name":"v1.2.0","body":"Corrections Bluetooth\nversionCode: 7\n","assets":[
            {"name":"notes.txt","browser_download_url":"https://x/notes.txt","size":3},
            {"name":"Poignet-1.2.0.apk","browser_download_url":"https://github.com/o/r/releases/download/v1.2.0/Poignet-1.2.0.apk","size":4500000}]}"""
        val r = AppRelease.parse(json)!!
        assertEquals("1.2.0", r.versionName)
        assertEquals(7, r.versionCode)
        assertEquals("Corrections Bluetooth", r.notes)
        assertEquals(4_500_000, r.size)
        assertEquals(true, r.url.endsWith(".apk"))
    }

    @Test
    fun rejectsReleaseWithoutApkOrVersion() {
        assertNull(AppRelease.parse("""{"tag_name":"v1","body":"versionCode: 2","assets":[]}"""))
        assertNull(AppRelease.parse("""{"tag_name":"v1","body":"rien","assets":[{"name":"a.apk","browser_download_url":"u","size":1}]}"""))
        assertNull(AppRelease.parse("pas du json"))
    }
}
