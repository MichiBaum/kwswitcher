package com.michibaum.kwswitcher.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppVersionTest {

    @Test
    fun `AppVersion current resolves filtered Maven project version from classpath`() {
        val current = AppVersion.current
        assertTrue(current.isNotBlank(), "AppVersion.current must not be blank")
        assertFalse(current.startsWith("\${"), "AppVersion.current must not contain an unexpanded Maven placeholder")
        assertTrue(current.first().isDigit(), "Filtered project.version should start with a numeric major version")
    }

    @Test
    fun `resolveVersion prefers valid property then manifest version then dev fallback`() {
        assertEquals("1.3.0", AppVersion.resolveVersion(rawProperty = "1.3.0", manifestVersion = "1.2.0"))
        assertEquals("1.3.0-SNAPSHOT", AppVersion.resolveVersion(rawProperty = " 1.3.0-SNAPSHOT ", manifestVersion = null))
        assertEquals("1.2.0", AppVersion.resolveVersion(rawProperty = "\${project.version}", manifestVersion = "1.2.0"))
        assertEquals("1.2.0", AppVersion.resolveVersion(rawProperty = "   ", manifestVersion = "1.2.0"))
        assertEquals("1.2.0", AppVersion.resolveVersion(rawProperty = null, manifestVersion = " 1.2.0 "))
        assertEquals(
            AppVersion.FALLBACK_VERSION,
            AppVersion.resolveVersion(rawProperty = "\${project.version}", manifestVersion = "\${project.version}"),
        )
        assertEquals(AppVersion.FALLBACK_VERSION, AppVersion.resolveVersion(rawProperty = null, manifestVersion = null))
    }

    @Test
    fun `displayTag normalizes single leading lowercase v prefix`() {
        assertEquals("v1.3.0", AppVersion.displayTag("1.3.0"))
        assertEquals("v1.3.0-SNAPSHOT", AppVersion.displayTag("1.3.0-SNAPSHOT"))
        assertEquals("v1.3.0", AppVersion.displayTag("v1.3.0"))
        assertEquals("v1.3.0", AppVersion.displayTag("V1.3.0"))
        assertEquals("vdev", AppVersion.displayTag("   "))
    }
}
