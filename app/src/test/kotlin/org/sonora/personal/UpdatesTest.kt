package org.sonora.personal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * What decides whether an update is offered and where it is downloaded from: how versions and builds are set
 * against each other, and which published files are taken for a release at all.
 */
class UpdatesTest {
    private fun file(version: String, apk: String, sha256: String, rest: String) =
        "{\"version\":\"$version\",\"apk\":\"$apk\",\"sha256\":\"$sha256\"$rest}"

    private fun refused(what: String, text: String) {
        try {
            Updates.parse(text, false)
        } catch (expected: Exception) {
            return // As it should be.
        }
        fail("$what was taken for a release")
    }

    @Test fun aLaterVersionComesAfter() {
        assertTrue(Updates.after("0.13.2", "0.13.1"))
        assertTrue(Updates.after("0.14", "0.13.9"))
        assertTrue(Updates.after("1.0", "0.99.99"))
        // Figure by figure, not letter by letter: ten is after nine.
        assertTrue(Updates.after("0.13.10", "0.13.9"))
        assertTrue(Updates.after("0.13.1.1", "0.13.1"))
    }

    @Test fun theSameOrAnEarlierVersionDoesNot() {
        assertFalse(Updates.after("0.13.1", "0.13.1"))
        assertFalse(Updates.after("0.13.1", "0.13.2"))
        assertFalse(Updates.after("0.13.9", "0.13.10"))
        // A figure left out counts as nought.
        assertFalse(Updates.after("0.13", "0.13.0"))
        assertFalse(Updates.after("0.13.0", "0.13"))
        // What follows a figure is not part of it.
        assertFalse(Updates.after("0.13.1-personal", "0.13.1"))
    }

    @Test fun aLaterBuildOfTheSameVersionIsAhead() {
        assertTrue(Updates.ahead("0.13.1", 170, "0.13.1", 162))
        assertFalse(Updates.ahead("0.13.1", 162, "0.13.1", 162))
        assertFalse(Updates.ahead("0.13.1", 160, "0.13.1", 162))
    }

    @Test fun aBuildDecidesOnlyWhereBothSayTheirs() {
        assertFalse(Updates.ahead("0.13.1", 170, "0.13.1", 0))
        assertFalse(Updates.ahead("0.13.1", 0, "0.13.1", 162))
    }

    @Test fun theVersionDecidesBeforeTheBuild() {
        assertTrue(Updates.ahead("0.13.2", 1, "0.13.1", 900))
        // An earlier version is never offered, however many commits it was built from.
        assertFalse(Updates.ahead("0.13.0", 900, "0.13.1", 1))
    }

    @Test fun aReleaseIsReadAsPublished() {
        val release = Updates.parse(
            file("0.13.2", APK, SUM, ",\"size\":13566728,\"build\":171,\"notes\":[\"One thing\",\"\",\"Another\"]"),
            false
        )
        assertEquals("0.13.2", release.version)
        assertEquals(APK, release.apk)
        assertEquals(SUM, release.sha256)
        assertEquals(13566728L, release.size)
        assertEquals(171, release.build)
        assertEquals("• One thing\n• Another", release.notes)
        assertEquals("0.13.2", release.name())
        assertEquals("0.13.2+171", release.key())
    }

    @Test fun aTestVersionIsNamedByItsBuild() {
        val test = Updates.parse(file("0.13.2", APK, SUM, ",\"build\":171"), true)
        assertEquals("0.13.2 (171)", test.name())
        assertEquals("0.13.2+171p", test.key())
        // Without a build there is nothing to name it by, and a build below nought is none.
        assertEquals("0.13.2", Updates.parse(file("0.13.2", APK, SUM, ""), true).name())
        assertEquals(0, Updates.parse(file("0.13.2", APK, SUM, ",\"build\":-5"), true).build)
    }

    @Test fun notesMayBeOneText() {
        assertEquals("Fixes.", Updates.parse(file("0.13.2", APK, SUM, ",\"notes\":\"  Fixes.  \""), false).notes)
        assertEquals("", Updates.parse(file("0.13.2", APK, SUM, ""), false).notes)
    }

    @Test fun longNotesAreCutShort() {
        val lines = StringBuilder()
        for (i in 0 until 30) lines.append(if (i > 0) "," else "").append("\"line ").append(i).append("\"")
        val notes = Updates.parse(file("0.13.2", APK, SUM, ",\"notes\":[$lines]"), false).notes
        assertEquals(20, notes.split("\n").size)
        val wide = "x".repeat(400)
        assertEquals(2 + 160 + 1, Updates.parse(file("0.13.2", APK, SUM, ",\"notes\":[\"$wide\"]"), false).notes.length)
        assertEquals(
            1500 + 1,
            Updates.parse(file("0.13.2", APK, SUM, ",\"notes\":\"" + "y".repeat(4000) + "\""), false).notes.length
        )
    }

    @Test fun anApkFromAnywhereElseIsRefused() {
        refused("an APK on another site", file("0.13.2", "https://example.com/Sonora.apk", SUM, ""))
        refused(
            "an APK in another repository",
            file("0.13.2", "https://github.com/someone/else/releases/download/v1/Sonora.apk", SUM, "")
        )
        refused(
            "an APK of a repository named alike",
            file("0.13.2", "https://github.com/77KiD/sonora-android-languages-2/releases/download/v1/Sonora.apk", SUM, "")
        )
        refused("an APK over plain HTTP", file("0.13.2", APK.replace("https://", "http://"), SUM, ""))
        refused(
            "an APK on a site that only starts alike",
            file("0.13.2", "https://github.com.example.com/77KiD/sonora-android-languages/releases/download/v1/Sonora.apk", SUM, "")
        )
    }

    @Test fun aReleaseWithoutAChecksumIsRefused() {
        refused("no checksum", file("0.13.2", APK, "", ""))
        refused("a short checksum", file("0.13.2", APK, SUM.substring(1), ""))
        refused("a checksum that is not hex", file("0.13.2", APK, SUM.substring(1) + "z", ""))
        refused("a file that leaves the checksum out", "{\"version\":\"0.13.2\",\"apk\":\"$APK\"}")
    }

    @Test fun aReleaseWithoutAVersionIsRefused() {
        refused("a version that is not figures", file("latest", APK, SUM, ""))
        refused("a version with something after it", file("0.13.2-personal", APK, SUM, ""))
        refused("a version of one figure", file("13", APK, SUM, ""))
        refused("a file that leaves the version out", "{\"apk\":\"$APK\",\"sha256\":\"$SUM\"}")
        refused("what is not a file of this kind", "<html>Not Found</html>")
    }

    private companion object {
        const val APK =
            "https://github.com/77KiD/sonora-android-languages/releases/download/v0.13.2/Sonora-Personal-0.13.2-release.apk"
        const val SUM = "8ce89b2832faed2a1e3c4c9ab52c1836624afc3bbe088dc877e4faff9fe2f785"
    }
}
