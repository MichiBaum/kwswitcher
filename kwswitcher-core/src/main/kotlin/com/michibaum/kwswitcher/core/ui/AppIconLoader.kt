package com.michibaum.kwswitcher.core.ui

import io.github.oshai.kotlinlogging.KotlinLogging
import java.awt.Image
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

private val logger = KotlinLogging.logger {}

/**
 * Decodes multi-resolution PNG icon frames embedded inside `icons/kwswitcher.ico`
 * for Swing top-level windows (`JFrame.iconImages` / `JDialog.iconImages`).
 */
object AppIconLoader {

    private const val ICO_RESOURCE_PATH: String = "icons/kwswitcher.ico"
    private const val ICO_HEADER_BYTES: Int = 6
    private const val ICO_DIR_ENTRY_BYTES: Int = 16
    private const val ICO_TYPE_ICON: Int = 1
    private const val USHORT_MASK: Int = 0xFFFF

    val icons: List<Image> by lazy { loadIconsFromResource(ICO_RESOURCE_PATH) }

    internal fun loadIconsFromResource(resourcePath: String): List<Image> {
        val bytes = try {
            Thread.currentThread()
                .contextClassLoader
                .getResourceAsStream(resourcePath)
                ?.use { it.readAllBytes() }
        } catch (e: IOException) {
            logger.debug(e) { "Failed reading icon resource $resourcePath" }
            null
        } ?: return emptyList()

        return decodeIcoBytes(bytes)
    }

    internal fun decodeIcoBytes(bytes: ByteArray): List<Image> {
        if (bytes.size < ICO_HEADER_BYTES) {
            return emptyList()
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val reserved = buffer.short.toInt() and USHORT_MASK
        val type = buffer.short.toInt() and USHORT_MASK
        val count = buffer.short.toInt() and USHORT_MASK
        val minOffset = ICO_HEADER_BYTES + count * ICO_DIR_ENTRY_BYTES
        if (reserved != 0 || type != ICO_TYPE_ICON || count <= 0 || bytes.size < minOffset) {
            return emptyList()
        }

        val frames = mutableListOf<Pair<Int, Int>>()
        repeat(count) {
            buffer.position(buffer.position() + 8)
            val bytesInRes = buffer.int
            val imageOffset = buffer.int
            if (bytesInRes > 0 && imageOffset >= minOffset && imageOffset + bytesInRes <= bytes.size) {
                frames.add(imageOffset to bytesInRes)
            }
        }

        return frames.mapNotNull { (offset, length) ->
            try {
                ImageIO.read(ByteArrayInputStream(bytes, offset, length))
            } catch (e: IOException) {
                logger.debug(e) { "Skipping unreadable ICO frame at offset=$offset" }
                null
            }
        }
    }
}
