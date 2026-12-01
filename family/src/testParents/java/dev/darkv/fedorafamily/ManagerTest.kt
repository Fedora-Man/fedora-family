package dev.darkv.fedorafamily

import dev.darkv.fedorafamily.manage.deviceName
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
}
