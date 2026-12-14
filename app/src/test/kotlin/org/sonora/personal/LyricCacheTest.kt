package org.sonora.personal

import android.content.Context
import android.content.ContextWrapper
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What [LyricCache] keeps, for how long, and that a song is asked about again when it should be. */
class LyricCacheTest {
    @get:Rule val disk = TemporaryFolder()
    private lateinit var context: Context
    private lateinit var folder: File

    @Before fun open() {
        val cache = disk.newFolder("cache")
        folder = File(cache, "lyrics")
        context = object : ContextWrapper(null) {
            override fun getCacheDir(): File = cache
        }
    }

    private fun found() = JSONObject("{\"lines\":[{\"text\":\"歌詞\"}],\"synced\":true,\"source\":\"LRCLIB\"}")

    private fun none(unsure: Boolean) = JSONObject("{\"lines\":[],\"synced\":false}").put("unsure", unsure)

    private fun aged(days: Long) {
        for (file in folder.listFiles()!!) assertTrue(file.setLastModified(System.currentTimeMillis() - days * DAY))
    }

    @Test fun lyricsThatWereFoundAreReadBack() {
        assertNull(LyricCache.read(context, "a|words", "lrclib "))
        LyricCache.write(context, "a|words", "lrclib kugou ", found())
        assertEquals(found().toString(), LyricCache.read(context, "a|words", "lrclib kugou ").toString())
        // Whatever services are on now: what was found stays found.
        assertNotNull(LyricCache.read(context, "a|words", ""))
        assertNull(LyricCache.read(context, "a|lines", "lrclib kugou "))
        assertNull(LyricCache.read(context, "b|words", "lrclib kugou "))
    }

    @Test fun aSongWithoutLyricsIsAskedAgainOfOtherServices() {
        LyricCache.write(context, "m|words", "lrclib ", none(false))
        assertNotNull(LyricCache.read(context, "m|words", "lrclib "))
        assertNull(LyricCache.read(context, "m|words", "lrclib kugou "))
    }

    @Test fun anAnswerAServiceMayHaveFailedBehindIsNotKept() {
        LyricCache.write(context, "u|words", "lrclib ", none(true))
        assertNull(LyricCache.read(context, "u|words", "lrclib "))
        LyricCache.write(context, "u|words", "lrclib ", null)
        assertNull(LyricCache.read(context, "u|words", "lrclib "))
    }

    @Test fun whatIsKeptGrowsOld() {
        LyricCache.write(context, "old|words", "x ", found())
        LyricCache.write(context, "none|words", "x ", none(false))
        aged(2)
        assertNotNull(LyricCache.read(context, "none|words", "x "))
        aged(4)
        assertNotNull("lyrics found four days ago are still read", LyricCache.read(context, "old|words", "x "))
        assertNull("a song that had none four days ago is asked again", LyricCache.read(context, "none|words", "x "))
        aged(91)
        assertNull("lyrics found 91 days ago are asked again", LyricCache.read(context, "old|words", "x "))
        // A file from a time that has not come, as after the clock was set back, is not believed either.
        LyricCache.write(context, "ahead|words", "x ", found())
        aged(-2)
        assertNull(LyricCache.read(context, "ahead|words", "x "))
    }

    @Test fun pastFourHundredSongsTheOldestFiftyGo() {
        for (i in 0 until 400) LyricCache.write(context, "n$i", "x ", found())
        assertEquals(400, folder.listFiles()!!.size)
        // The first fifty were written longest ago.
        val all = folder.listFiles()!!
        val now = System.currentTimeMillis()
        for (i in 0 until 400) assertTrue(File(folder, name("n$i")).setLastModified(now - (400 - i) * 1000L))
        LyricCache.write(context, "n400", "x ", found())
        assertEquals(351, folder.listFiles { _, name -> name.endsWith(".json") }!!.size)
        assertNull(LyricCache.read(context, "n0", "x "))
        assertNull(LyricCache.read(context, "n49", "x "))
        assertNotNull(LyricCache.read(context, "n50", "x "))
        assertNotNull(LyricCache.read(context, "n400", "x "))
        assertEquals(400, all.size)
    }

    @Test fun aFileNameTellsNothingOfTheSong() {
        LyricCache.write(context, "spotify:4uLU6hMCjMI75M1A2tKUQC|words", "x ", found())
        for (name in folder.list()!!) assertTrue(name, name.matches(Regex("[0-9a-f]{64}\\.json")))
    }

    private companion object {
        const val DAY = 24L * 3600 * 1000

        /** The file a song is kept in, as [LyricCache] names it. */
        fun name(song: String): String {
            val name = StringBuilder()
            for (b in MessageDigest.getInstance("SHA-256").digest(song.toByteArray(Charsets.UTF_8))) {
                name.append(String.format("%02x", b))
            }
            return "$name.json"
        }
    }
}
