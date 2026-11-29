package com.michibaum.kwswitcher.core.ui

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverlayBoundsCalculatorTest {

    @Test
    fun `compute sizes exact rows without scrolling for zero small and medium window counts under 75 percent cap`() {
        val workArea = Rectangle(0, 0, 1920, 1040)
        val chromeHeight = 44

        // 0 items -> 1-row empty state height (44 + 40 = 84), centered
        val emptySpec = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(chromeHeight = chromeHeight, itemCount = 0, workArea = workArea),
        )
        assertEquals(84, emptySpec.bounds.height)
        assertEquals(720, emptySpec.bounds.width)
        assertEquals((1920 - 720) / 2, emptySpec.bounds.x)
        assertEquals((1040 - 84) / 2, emptySpec.bounds.y)
        assertEquals(emptySpec.bounds.y, emptySpec.anchoredTopY)
        assertFalse(emptySpec.verticalScrollNeeded)

        // 3 items -> 44 + 120 = 164px (shrinks below legacy 440px height)
        val threeSpec = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(chromeHeight = chromeHeight, itemCount = 3, workArea = workArea),
        )
        assertEquals(164, threeSpec.bounds.height)
        assertFalse(threeSpec.verticalScrollNeeded)

        // 15 items (>10 items) -> 44 + 600 = 644px <= 780px (75% of 1040), no scrolling!
        val fifteenSpec = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(chromeHeight = chromeHeight, itemCount = 15, workArea = workArea),
        )
        assertEquals(644, fifteenSpec.bounds.height)
        assertTrue(fifteenSpec.bounds.height <= (workArea.height * 75) / 100)
        assertFalse(fifteenSpec.verticalScrollNeeded)
    }

    @Test
    fun `compute caps height at whole rows within maxHeightPercent and enables scrolling when exceeded`() {
        val workArea = Rectangle(0, 0, 1920, 1040)
        val chromeHeight = 44
        // 75% of 1040 = 780px -> 780 - 44 = 736px -> 18 whole rows (18 * 40 + 44 = 764px)
        val eighteenSpec = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(chromeHeight = chromeHeight, itemCount = 18, workArea = workArea),
        )
        assertEquals(764, eighteenSpec.bounds.height)
        assertFalse(eighteenSpec.verticalScrollNeeded)

        val twentyFiveSpec = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(chromeHeight = chromeHeight, itemCount = 25, workArea = workArea),
        )
        assertEquals(764, twentyFiveSpec.bounds.height)
        assertTrue(twentyFiveSpec.bounds.height <= (workArea.height * 75) / 100)
        assertTrue(twentyFiveSpec.verticalScrollNeeded)

        // Custom 40% cap -> 416px -> (416 - 44) / 40 = 9 rows -> 44 + 360 = 404px
        val custom40Spec = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(
                chromeHeight = chromeHeight,
                itemCount = 15,
                maxHeightPercent = 40,
                workArea = workArea,
            ),
        )
        assertEquals(404, custom40Spec.bounds.height)
        assertTrue(custom40Spec.verticalScrollNeeded)
    }

    @Test
    fun `compute preserves anchoredTopY while filtering and clamps upward if growth exceeds bottom of workArea`() {
        val workArea = Rectangle(100, 50, 1920, 1000)
        val chromeHeight = 44

        val opened = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(chromeHeight = chromeHeight, itemCount = 14, workArea = workArea),
        )
        val initialTopY = opened.bounds.y
        assertEquals(initialTopY, opened.anchoredTopY)

        // Shrink to 2 items -> top Y remains anchored
        val narrowed = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(
                chromeHeight = chromeHeight,
                itemCount = 2,
                workArea = workArea,
                previousAnchoredTopY = opened.anchoredTopY,
            ),
        )
        assertEquals(chromeHeight + 2 * 40, narrowed.bounds.height)
        assertEquals(initialTopY, narrowed.bounds.y)
        assertEquals(initialTopY, narrowed.anchoredTopY)

        // If prior anchor was low on screen (e.g. opened with 1 window at y=508) and later grows to 16 items (684px),
        // y clamps to 50 + 1000 - 684 = 366 so the bottom never overflows workArea (1050)
        val lowAnchor = 508
        val grownFromLowAnchor = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(
                chromeHeight = chromeHeight,
                itemCount = 16,
                workArea = workArea,
                previousAnchoredTopY = lowAnchor,
            ),
        )
        assertEquals(684, grownFromLowAnchor.bounds.height)
        assertEquals(366, grownFromLowAnchor.bounds.y)
        assertTrue(grownFromLowAnchor.bounds.y + grownFromLowAnchor.bounds.height <= workArea.y + workArea.height)
        assertEquals(lowAnchor, grownFromLowAnchor.anchoredTopY)
    }

    @Test
    fun `compute handles null workArea and clamps out-of-range percentages safely`() {
        val nullAreaSpec = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(
                chromeHeight = 40,
                itemCount = 5,
                maxHeightPercent = 5,
                workArea = null,
            ),
        )
        assertNull(nullAreaSpec.anchoredTopY)
        assertEquals(720, nullAreaSpec.bounds.width)
        // Clamped to 20% of 1080 fallback = 216px -> (216 - 40) / 40 = 4 rows -> 200px
        assertEquals(200, nullAreaSpec.bounds.height)
        assertTrue(nullAreaSpec.verticalScrollNeeded)
    }

    @Test
    fun `resolveLogicalWorkArea converts HiDPI physical bounds preserves offscreen test bounds and falls back cleanly`() {
        // 2560x1440 monitor at 125% scaling -> Swing logical bounds 2048x1152, work area 2048x1114
        val scaledDisplay = DisplayScaleDescriptor(
            logicalBounds = Rectangle(0, 0, 2048, 1152),
            logicalWorkArea = Rectangle(0, 0, 2048, 1114),
            scaleX = 1.25,
            scaleY = 1.25,
        )
        val win32PhysicalWorkArea = Rectangle(0, 0, 2560, 1392)
        val resolved = OverlayBoundsCalculator.resolveLogicalWorkArea(
            rawWorkArea = win32PhysicalWorkArea,
            displaysProvider = { listOf(scaledDisplay) },
            pointerDisplayProvider = { scaledDisplay },
        )
        assertEquals(Rectangle(0, 0, 2048, 1114), resolved)

        // Synthetic off-screen test workArea (-32000, -32000) is preserved verbatim even on scaled displays
        val offscreenTestRect = Rectangle(-32_000, -32_000, 800, 600)
        val preserved = OverlayBoundsCalculator.resolveLogicalWorkArea(
            rawWorkArea = offscreenTestRect,
            displaysProvider = { listOf(scaledDisplay) },
            pointerDisplayProvider = { scaledDisplay },
        )
        assertEquals(offscreenTestRect, preserved)

        // Null raw workArea falls back to active/default display's logical work area
        val fallback = OverlayBoundsCalculator.resolveLogicalWorkArea(
            rawWorkArea = null,
            displaysProvider = { listOf(scaledDisplay) },
            pointerDisplayProvider = { null },
        )
        assertEquals(scaledDisplay.logicalWorkArea, fallback)

        // Mixed-DPI secondary monitor whose physical X doesn't match logicalBounds.x * scaleX falls back to pointer display
        val primary4k200 = DisplayScaleDescriptor(
            logicalBounds = Rectangle(0, 0, 1920, 1080),
            logicalWorkArea = Rectangle(0, 0, 1920, 1032),
            scaleX = 2.0,
            scaleY = 2.0,
        )
        val secondaryQhd125 = DisplayScaleDescriptor(
            logicalBounds = Rectangle(1920, 0, 2048, 1152),
            logicalWorkArea = Rectangle(1920, 0, 2048, 1114),
            scaleX = 1.25,
            scaleY = 1.25,
        )
        val mixedSecondaryRaw = Rectangle(3840, 0, 2560, 1392)
        val mixedResolved = OverlayBoundsCalculator.resolveLogicalWorkArea(
            rawWorkArea = mixedSecondaryRaw,
            displaysProvider = { listOf(primary4k200, secondaryQhd125) },
            pointerDisplayProvider = { secondaryQhd125 },
        )
        assertEquals(secondaryQhd125.logicalWorkArea, mixedResolved)
    }
}
