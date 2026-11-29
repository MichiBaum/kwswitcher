package com.michibaum.kwswitcher.core.ui

import com.michibaum.kwswitcher.core.config.SwitcherConfig
import io.github.oshai.kotlinlogging.KotlinLogging
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.HeadlessException
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import kotlin.math.abs
import kotlin.math.roundToInt

private val logger = KotlinLogging.logger {}

/**
 * Snapshot of an AWT display's logical bounds, usable work area, and HiDPI transform scale factors.
 */
internal data class DisplayScaleDescriptor(
    val logicalBounds: Rectangle,
    val logicalWorkArea: Rectangle,
    val scaleX: Double,
    val scaleY: Double,
) {
    val isScaled: Boolean
        get() = abs(scaleX - OverlayBoundsCalculator.UNIT_SCALE) > OverlayBoundsCalculator.SCALE_EPSILON ||
            abs(scaleY - OverlayBoundsCalculator.UNIT_SCALE) > OverlayBoundsCalculator.SCALE_EPSILON
}

/**
 * Input metrics for computing dynamic [SwitcherOverlay] bounds and scrollbar visibility.
 */
internal data class OverlayLayoutInputs(
    val overlayWidth: Int = OverlayBoundsCalculator.DEFAULT_OVERLAY_WIDTH,
    val chromeHeight: Int,
    val rowHeight: Int = OverlayBoundsCalculator.DEFAULT_ROW_HEIGHT,
    val itemCount: Int,
    val maxHeightPercent: Int = SwitcherConfig.DEFAULT_MAX_OVERLAY_HEIGHT_PERCENT,
    val workArea: Rectangle?,
    val previousAnchoredTopY: Int? = null,
)

/**
 * Resolved Swing logical bounds, vertical scrollbar policy flag, and top-edge anchor coordinate.
 */
internal data class OverlayLayoutSpec(val bounds: Rectangle, val verticalScrollNeeded: Boolean, val anchoredTopY: Int?)

/**
 * Pure layout calculator for sizing and positioning [SwitcherOverlay] dynamically up to a percentage
 * of the active monitor's logical work area while keeping the top edge anchored during live filtering.
 */
internal object OverlayBoundsCalculator {

    const val DEFAULT_OVERLAY_WIDTH: Int = 720
    const val MIN_OVERLAY_WIDTH: Int = 320
    const val DEFAULT_ROW_HEIGHT: Int = 40
    const val UNIT_SCALE: Double = 1.0
    const val SCALE_EPSILON: Double = 0.01

    private const val PERCENT_BASE: Int = 100
    private const val FALLBACK_SCREEN_HEIGHT: Int = 1080
    private const val OFFSCREEN_TEST_COORDINATE_THRESHOLD: Int = -16_000
    private const val BOUNDS_TOLERANCE_PX: Int = 4

    /**
     * Computes the target Swing [Rectangle], scrollbar requirement, and anchored top `Y` coordinate.
     */
    fun compute(inputs: OverlayLayoutInputs): OverlayLayoutSpec {
        val safeRowHeight = inputs.rowHeight.coerceAtLeast(1)
        val safeChromeHeight = inputs.chromeHeight.coerceAtLeast(0)
        val clampedPercent = inputs.maxHeightPercent.coerceIn(
            SwitcherConfig.MIN_OVERLAY_HEIGHT_PERCENT,
            SwitcherConfig.MAX_OVERLAY_HEIGHT_PERCENT,
        )
        val effectiveRows = maxOf(1, inputs.itemCount)

        val validWorkArea = inputs.workArea?.takeIf { it.width > 0 && it.height > 0 }
        val referenceHeight = validWorkArea?.height ?: FALLBACK_SCREEN_HEIGHT
        val maxAllowedHeight = (referenceHeight * clampedPercent) / PERCENT_BASE
        val availableListHeight = (maxAllowedHeight - safeChromeHeight).coerceAtLeast(safeRowHeight)
        val maxFittingRows = (availableListHeight / safeRowHeight).coerceAtLeast(1)

        val verticalScrollNeeded = effectiveRows > maxFittingRows
        val visibleRows = if (verticalScrollNeeded) maxFittingRows else effectiveRows
        val targetHeight = safeChromeHeight + visibleRows * safeRowHeight

        if (validWorkArea == null) {
            val targetWidth = inputs.overlayWidth.coerceAtLeast(MIN_OVERLAY_WIDTH)
            return OverlayLayoutSpec(
                bounds = Rectangle(0, 0, targetWidth, targetHeight),
                verticalScrollNeeded = verticalScrollNeeded,
                anchoredTopY = inputs.previousAnchoredTopY,
            )
        }

        val targetWidth = inputs.overlayWidth
            .coerceAtMost(validWorkArea.width)
            .coerceAtLeast(minOf(MIN_OVERLAY_WIDTH, validWorkArea.width))
        val targetX = validWorkArea.x + (validWorkArea.width - targetWidth) / 2
        val maxTopY = (validWorkArea.y + validWorkArea.height - targetHeight).coerceAtLeast(validWorkArea.y)

        val priorAnchor = inputs.previousAnchoredTopY
        return if (priorAnchor == null) {
            val centeredY = (validWorkArea.y + (validWorkArea.height - targetHeight) / 2)
                .coerceIn(validWorkArea.y, maxTopY)
            OverlayLayoutSpec(
                bounds = Rectangle(targetX, centeredY, targetWidth, targetHeight),
                verticalScrollNeeded = verticalScrollNeeded,
                anchoredTopY = centeredY,
            )
        } else {
            val clampedY = priorAnchor.coerceIn(validWorkArea.y, maxTopY)
            OverlayLayoutSpec(
                bounds = Rectangle(targetX, clampedY, targetWidth, targetHeight),
                verticalScrollNeeded = verticalScrollNeeded,
                anchoredTopY = priorAnchor,
            )
        }
    }

    /**
     * Normalizes a Win32 physical monitor work area into Swing logical user-space coordinates,
     * falling back to the active/default AWT screen's logical usable bounds when [rawWorkArea] is `null`.
     */
    fun resolveLogicalWorkArea(
        rawWorkArea: Rectangle?,
        displaysProvider: () -> List<DisplayScaleDescriptor> = ::captureSystemDisplays,
        pointerDisplayProvider: () -> DisplayScaleDescriptor? = ::capturePointerDisplay,
    ): Rectangle? {
        val displays = displaysProvider()
        if (rawWorkArea == null || rawWorkArea.width <= 0 || rawWorkArea.height <= 0) {
            return (pointerDisplayProvider() ?: displays.firstOrNull())?.logicalWorkArea?.let(::Rectangle)
        }
        return normalizeAgainstDisplays(
            rawWorkArea = rawWorkArea,
            displays = displays,
            pointerDisplayProvider = pointerDisplayProvider,
        )
    }

    internal fun normalizeAgainstDisplays(
        rawWorkArea: Rectangle,
        displays: List<DisplayScaleDescriptor>,
        pointerDisplayProvider: () -> DisplayScaleDescriptor? = { null },
    ): Rectangle {
        if (displays.isEmpty() || isSyntheticOffscreenBounds(rawWorkArea)) {
            return Rectangle(rawWorkArea)
        }

        val matchedScaled = displays.firstOrNull { display ->
            display.isScaled && matchesScaledPhysicalBounds(rawWorkArea, display)
        }
        if (matchedScaled != null) {
            val physOriginX = (matchedScaled.logicalBounds.x * matchedScaled.scaleX).roundToInt()
            val physOriginY = (matchedScaled.logicalBounds.y * matchedScaled.scaleY).roundToInt()
            val logicalX = matchedScaled.logicalBounds.x +
                ((rawWorkArea.x - physOriginX) / matchedScaled.scaleX).roundToInt()
            val logicalY = matchedScaled.logicalBounds.y +
                ((rawWorkArea.y - physOriginY) / matchedScaled.scaleY).roundToInt()
            val logicalW = (rawWorkArea.width / matchedScaled.scaleX).roundToInt().coerceAtLeast(1)
            val logicalH = (rawWorkArea.height / matchedScaled.scaleY).roundToInt().coerceAtLeast(1)
            return Rectangle(logicalX, logicalY, logicalW, logicalH)
        }

        val insideAnyLogical = displays.any { display ->
            containsWithTolerance(outer = display.logicalBounds, inner = rawWorkArea)
        }
        if (!insideAnyLogical && displays.any { it.isScaled }) {
            pointerDisplayProvider()?.logicalWorkArea?.let { return Rectangle(it) }
        }

        return Rectangle(rawWorkArea)
    }

    private fun isSyntheticOffscreenBounds(rect: Rectangle): Boolean =
        rect.x <= OFFSCREEN_TEST_COORDINATE_THRESHOLD || rect.y <= OFFSCREEN_TEST_COORDINATE_THRESHOLD

    private fun matchesScaledPhysicalBounds(rawWorkArea: Rectangle, display: DisplayScaleDescriptor): Boolean {
        val physBounds = Rectangle(
            (display.logicalBounds.x * display.scaleX).roundToInt(),
            (display.logicalBounds.y * display.scaleY).roundToInt(),
            (display.logicalBounds.width * display.scaleX).roundToInt(),
            (display.logicalBounds.height * display.scaleY).roundToInt(),
        )
        val exceedsLogical = rawWorkArea.width > display.logicalBounds.width + BOUNDS_TOLERANCE_PX ||
            rawWorkArea.height > display.logicalBounds.height + BOUNDS_TOLERANCE_PX
        val shrinksBelowLogical = (display.scaleX < UNIT_SCALE || display.scaleY < UNIT_SCALE) &&
            !containsWithTolerance(outer = display.logicalBounds, inner = rawWorkArea)
        return (exceedsLogical || shrinksBelowLogical) &&
            containsWithTolerance(outer = physBounds, inner = rawWorkArea)
    }

    private fun containsWithTolerance(outer: Rectangle, inner: Rectangle): Boolean =
        inner.x >= outer.x - BOUNDS_TOLERANCE_PX &&
            inner.y >= outer.y - BOUNDS_TOLERANCE_PX &&
            inner.x + inner.width <= outer.x + outer.width + BOUNDS_TOLERANCE_PX &&
            inner.y + inner.height <= outer.y + outer.height + BOUNDS_TOLERANCE_PX

    private fun captureSystemDisplays(): List<DisplayScaleDescriptor> {
        if (GraphicsEnvironment.isHeadless()) {
            return emptyList()
        }
        return try {
            val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val defaultDevice = env.defaultScreenDevice
            val orderedDevices = buildList {
                add(defaultDevice)
                for (device in env.screenDevices) {
                    if (device !== defaultDevice) {
                        add(device)
                    }
                }
            }
            orderedDevices.mapNotNull { device -> toDisplayDescriptor(device.defaultConfiguration) }
        } catch (e: HeadlessException) {
            logger.debug(e) { "Headless graphics environment when querying screen devices" }
            emptyList()
        }
    }

    private fun capturePointerDisplay(): DisplayScaleDescriptor? {
        if (GraphicsEnvironment.isHeadless()) {
            return null
        }
        return try {
            val gc = MouseInfo.getPointerInfo()?.device?.defaultConfiguration ?: return null
            toDisplayDescriptor(gc)
        } catch (e: HeadlessException) {
            logger.debug(e) { "Headless graphics environment when querying pointer display" }
            null
        } catch (e: SecurityException) {
            logger.debug(e) { "MouseInfo pointer lookup blocked by security manager" }
            null
        }
    }

    private fun toDisplayDescriptor(gc: GraphicsConfiguration): DisplayScaleDescriptor? {
        val bounds = gc.bounds
        if (bounds.width <= 0 || bounds.height <= 0) {
            return null
        }
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
        val workArea = Rectangle(
            bounds.x + insets.left,
            bounds.y + insets.top,
            (bounds.width - insets.left - insets.right).coerceAtLeast(1),
            (bounds.height - insets.top - insets.bottom).coerceAtLeast(1),
        )
        val transform = gc.defaultTransform
        return DisplayScaleDescriptor(
            logicalBounds = Rectangle(bounds),
            logicalWorkArea = workArea,
            scaleX = transform.scaleX.takeIf { it > 0.0 } ?: UNIT_SCALE,
            scaleY = transform.scaleY.takeIf { it > 0.0 } ?: UNIT_SCALE,
        )
    }
}
