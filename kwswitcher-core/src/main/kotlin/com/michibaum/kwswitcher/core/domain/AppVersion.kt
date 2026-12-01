package com.michibaum.kwswitcher.core.domain

import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.IOException
import java.util.Properties

private val logger = KotlinLogging.logger {}

/**
 * Resolves the running application version stamped at build time via `/kwswitcher-version.properties`,
 * falling back to JAR `Implementation-Version` metadata or `"dev"` when running from unfiltered classes.
 */
object AppVersion {
    private const val RESOURCE_PATH = "/kwswitcher-version.properties"
    private const val VERSION_KEY = "version"
    const val FALLBACK_VERSION = "dev"

    val current: String by lazy { loadFromClasspath() }

    /**
     * Formats [version] with a single leading `v` prefix (e.g., `"1.3.0"` -> `"v1.3.0"`).
     */
    fun displayTag(version: String = current): String {
        val normalized = version.trim().removePrefix("v").removePrefix("V").trim()
        return if (normalized.isEmpty()) {
            "v$FALLBACK_VERSION"
        } else {
            "v$normalized"
        }
    }

    internal fun resolveVersion(rawProperty: String?, manifestVersion: String?): String {
        val fromProps = sanitizeCandidate(rawProperty)
        if (fromProps != null) {
            return fromProps
        }
        val fromManifest = sanitizeCandidate(manifestVersion)
        return fromManifest ?: FALLBACK_VERSION
    }

    private fun sanitizeCandidate(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.startsWith("\${")) {
            return null
        }
        return trimmed
    }

    private fun loadFromClasspath(): String {
        val propVersion = try {
            AppVersion::class.java.getResourceAsStream(RESOURCE_PATH)?.use { stream ->
                val props = Properties()
                props.load(stream)
                props.getProperty(VERSION_KEY)
            }
        } catch (e: IOException) {
            logger.debug(e) { "Failed reading $RESOURCE_PATH from classpath" }
            null
        } catch (e: IllegalArgumentException) {
            logger.debug(e) { "Malformed properties syntax in $RESOURCE_PATH" }
            null
        }
        val manifestVersion = AppVersion::class.java.`package`?.implementationVersion
        return resolveVersion(rawProperty = propVersion, manifestVersion = manifestVersion)
    }
}
