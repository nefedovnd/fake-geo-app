package app.fakegeo.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeoPointTest {
    @Test
    fun signedCoordinatesAcceptBothDecimalSeparators() {
        assertEquals(-48.85837, parseCoordinate(" −48,85837 ", 90)!!, 0.0000001)
        assertEquals(2.294481, parseCoordinate("+2.294481", 180)!!, 0.0000001)
    }

    @Test
    fun invalidCoordinatesCannotReachTheLocationProvider() {
        assertNull(parseCoordinate("90.00001", 90))
        assertNull(parseCoordinate("-180.00001", 180))
        assertNull(parseCoordinate("NaN", 180))
        assertNull(parseCoordinate("1e2", 180))
        assertNull(GeoPoint.checked(0.0, Double.POSITIVE_INFINITY))
        assertEquals(GeoPoint(-90.0, 180.0), GeoPoint.checked(-90.0, 180.0))
    }

    @Test
    fun mapWrapsAcrossTheAntimeridian() {
        assertEquals(-179.0, wrapLongitude(181.0), 0.0)
        assertEquals(179.0, wrapLongitude(-181.0), 0.0)
        assertEquals(-180.0, wrapLongitude(180.0), 0.0)
    }
}
