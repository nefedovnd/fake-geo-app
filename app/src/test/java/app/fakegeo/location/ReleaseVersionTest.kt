package app.fakegeo.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseVersionTest {
    @Test
    fun comparesVersionComponentsAsNumbers() {
        assertTrue(ReleaseVersion.parse("1.10.0")!! > ReleaseVersion.parse("1.9.9")!!)
        assertEquals(ReleaseVersion(2, 1, 0), ReleaseVersion.parse("2.1.0"))
    }

    @Test
    fun rejectsNonStableVersionsAndOverflow() {
        assertNull(ReleaseVersion.parse("1.1.0-rc.1"))
        assertNull(ReleaseVersion.parse("1.01.0"))
        assertNull(ReleaseVersion.parse("2147483648.0.0"))
    }

    @Test
    fun countdownSupportsDurationsOverAnHour() {
        assertEquals("01:00", formatCountdown(60))
        assertEquals("1:00:00", formatCountdown(3_600))
        assertEquals("24:00:00", formatCountdown(86_400))
    }
}
