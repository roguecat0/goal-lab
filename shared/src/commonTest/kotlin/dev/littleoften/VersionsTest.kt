package dev.littleoften

import kotlin.test.*

class VersionsTest {
    @Test fun comparesNumerically() {
        assertTrue(compareVersions("1.10.0", "1.9.2") > 0)
        assertTrue(compareVersions("1.2.0", "1.3.0") < 0)
        assertEquals(0, compareVersions("1.2", "1.2.0"))
        assertTrue(compareVersions("2.0.0", "1.99.99") > 0)
    }
}
