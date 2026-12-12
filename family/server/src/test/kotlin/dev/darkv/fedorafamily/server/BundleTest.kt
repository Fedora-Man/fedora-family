package dev.darkv.fedorafamily.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BundleTest {
    private fun dir(): File = Files.createTempDirectory("bundle").toFile().apply { deleteOnExit() }

    @Test fun theHubOffersTheNewestAppsItCarries() {
        val from = dir()
        val into = dir()
        File(from, "FedoraFamily-0.27.0-kids-release.apk").writeText("old kids")
        File(from, "FedoraFamily-0.28.0.1-kids-release.apk").writeText("kids")
        File(from, "FedoraFamily-0.28.0.1-parents-release.apk").writeText("parents")
        File(from, "notes.txt").writeText("not an app")
        val r = bundledRelease(from, into)!!
        assertEquals("0.28.0.1", r.version)
        assertTrue(r.fromHub)
        assertEquals("", r.url)
        assertEquals("kids", File(into, "${r.kidsFile}.apk").readText())
        assertEquals("parents", File(into, "${r.parentsFile}.apk").readText())
        // Again, as after a restart: the same ids, nothing copied twice over.
        assertEquals(r, bundledRelease(from, into))
    }

    @Test fun aParentsAppOfAnotherVersionIsLeftOut() {
        val from = dir()
        File(from, "FedoraFamily-0.28.0-kids-release.apk").writeText("kids")
        File(from, "FedoraFamily-0.27.0-parents-release.apk").writeText("parents")
        assertEquals("", bundledRelease(from, dir())!!.parentsFile)
    }

    @Test fun noKidsAppNoRelease() {
        assertNull(bundledRelease(dir(), dir()))
        assertNull(bundledRelease(File("does-not-exist"), dir()))
    }
}
