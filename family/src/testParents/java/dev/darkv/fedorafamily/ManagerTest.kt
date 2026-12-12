package dev.darkv.fedorafamily

import dev.darkv.fedorafamily.manage.Change
import dev.darkv.fedorafamily.manage.changesSince
import dev.darkv.fedorafamily.manage.deviceName
import dev.darkv.fedorafamily.manage.parseChangelog
import dev.darkv.fedorafamily.manage.needsUpdate
import dev.darkv.fedorafamily.model.Command
import dev.darkv.fedorafamily.model.CommandType
import dev.darkv.fedorafamily.model.Kid
import dev.darkv.fedorafamily.model.KidStatus
import dev.darkv.fedorafamily.net.AppRelease
import dev.darkv.fedorafamily.net.kidsRelease
import dev.darkv.fedorafamily.net.newerVersion
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class ManagerTest {
    @Test
    fun `devices get names people know`() {
        assertEquals("Samsung Galaxy Tab (SM-X230)", deviceName("samsung SM-X230"))
        assertEquals("Samsung Galaxy phone (SM-S921B)", deviceName("samsung SM-S921B"))
        assertEquals("Honor NDL2-W09", deviceName("HONOR NDL2-W09"))
        assertEquals("Android emulator", deviceName("Google sdk_gphone64_x86_64"))
        assertEquals("Google Pixel 8", deviceName("Google Pixel 8"))
        assertEquals("Lenovo TB-X606F", deviceName("LENOVO Lenovo TB-X606F"))
        assertEquals("", deviceName(""))
    }

    @Test
    fun `the changelog reads by version, each line about one app or both`() {
        val log = parseChangelog(
            """
            # A note, not shown
            ## 0.29.0 · a date
            - Parents: What's new after an update.
            - Kids: Faster.
            ## 0.28.1
            - Both get this.
            ## 0.28.0
            - Parents: Old.
            """.trimIndent(),
        )
        assertEquals(listOf("0.29.0", "0.28.1", "0.28.0"), log.map { it.version })
        assertEquals(listOf(Change("parents", "What's new after an update."), Change("kids", "Faster.")), log[0].changes)
        assertEquals(listOf(Change("", "Both get this.")), log[1].changes)
        assertEquals(listOf("0.29.0", "0.28.1"), changesSince(log, "0.28.0", "0.29.0").map { it.version })
        assertEquals(listOf("0.28.1"), changesSince(log, "0.28.0", "0.28.1").map { it.version })
        // Updated from a version before the changelog was kept: only the new version's own lines.
        assertEquals(listOf("0.29.0"), changesSince(log, "", "0.29.0").map { it.version })
    }

    @Test
    fun `the changelog Family Parents carries reads, newest first`() {
        val log = parseChangelog(java.io.File("src/parents/assets/changelog.md").readText())
        assertTrue(log.isNotEmpty() && log.all { it.changes.isNotEmpty() })
        assertTrue(log.zipWithNext().all { (a, b) -> newerVersion(a.version, b.version) })
    }

    @Test
    fun `versions compare by number`() {
        assertTrue(newerVersion("0.14.0", "0.13.2"))
        assertTrue(newerVersion("0.13.10", "0.13.9"))
        assertTrue(newerVersion("1.0", "0.99.9"))
        assertTrue(newerVersion("0.14.0", ""))
        assertFalse(newerVersion("0.14.0", "0.14.0"))
        assertFalse(newerVersion("0.14", "0.14.0"))
        assertFalse(newerVersion("0.13.2", "0.14.0"))
    }

    @Test
    fun `the kids app is found in a GitHub release`() {
        val body = """{"tag_name":"v0.14.0","html_url":"https://github.com/Fedora-Man/fedora-family/releases/tag/v0.14.0",
            "assets":[{"name":"FamilyHub-0.14.0-docker.zip","browser_download_url":"https://github.com/x/hub.zip"},
            {"name":"FedoraFamily-0.14.0-parents-release.apk","browser_download_url":"https://github.com/x/p.apk"},
            {"name":"FedoraFamily-0.14.0-kids-release.apk","browser_download_url":"https://github.com/x/k.apk"}]}"""
        val r = kidsRelease(body)!!
        assertEquals("0.14.0", r.version)
        assertEquals("https://github.com/x/k.apk", r.url)
        assertNull(kidsRelease("""{"assets":[{"name":"FedoraFamily-0.14.0-kids-release.apk","browser_download_url":"https://evil.example/k.apk"}]}"""))
        assertNull(kidsRelease("""{"message":"Not Found"}"""))
    }

    @Test
    fun `a kid needs the update until it is on its way`() {
        val r = AppRelease("0.14.0", "https://github.com/x/k.apk")
        val old = Kid("k1", "Sara", status = KidStatus(version = "0.13.2"))
        assertTrue(needsUpdate(old, r))
        assertTrue(needsUpdate(Kid("k2", "Sam", status = KidStatus()), r))
        assertFalse(needsUpdate(Kid("k3", "New"), r))
        assertFalse(needsUpdate(old.copy(status = KidStatus(version = "0.14.0")), r))
        assertFalse(needsUpdate(old.copy(commands = listOf(Command("c", CommandType.INSTALL_URL, url = r.url))), r))
        assertFalse(needsUpdate(old, null))
    }
}
