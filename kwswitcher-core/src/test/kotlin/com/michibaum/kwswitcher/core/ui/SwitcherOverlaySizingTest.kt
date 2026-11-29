package com.michibaum.kwswitcher.core.ui

import com.michibaum.kwswitcher.core.config.SwitcherConfig
import com.michibaum.kwswitcher.core.config.ThemeManager
import com.michibaum.kwswitcher.core.coordinator.SwitcherCoordinator
import com.michibaum.kwswitcher.core.coordinator.SwitcherIntent
import com.michibaum.kwswitcher.core.domain.WindowHandle
import com.michibaum.kwswitcher.core.domain.WindowInfo
import com.michibaum.kwswitcher.core.sandbox.SandboxWindowSystem
import com.michibaum.kwswitcher.core.sandbox.SyntheticWindowIconPort
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeFalse
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SwitcherOverlaySizingTest {

    @Test
    fun `SwitcherOverlay fits more than 10 windows without scrolling anchors top edge on filter and caps at max percent`() {
        assumeFalse(GraphicsEnvironment.isHeadless())

        val workArea = Rectangle(-32_000, -32_000, 1920, 1080)
        val fourteenWindows = buildWindows(count = 14)
        val sandbox = SandboxWindowSystem(
            initialWindows = fourteenWindows,
            workArea = workArea,
        )

        SwitcherCoordinator(
            windowCatalog = sandbox,
            windowControl = sandbox,
        ).use { coordinator ->
            SyntheticWindowIconPort().use { iconPort ->
                var overlay: SwitcherOverlay? = null
                try {
                    SwingUtilities.invokeAndWait {
                        overlay = SwitcherOverlay(
                            coordinator = coordinator,
                            iconPort = iconPort,
                            workAreaNormalizer = { it },
                        )
                    }
                    val activeOverlay = requireNotNull(overlay)

                    // 1. Open with 14 windows (>10) on 1080p -> expands past 440px, shows all 14 without scrollbar
                    val opened = runBlocking {
                        coordinator.submitAndAwait(SwitcherIntent.ShowInteractive)
                    }
                    SwingUtilities.invokeAndWait { activeOverlay.render(opened) }

                    assertTrue(activeOverlay.dialog.height > 14 * OverlayBoundsCalculator.DEFAULT_ROW_HEIGHT)
                    assertTrue(activeOverlay.dialog.height <= (workArea.height * 75) / 100)
                    assertEquals(
                        ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                        activeOverlay.scrollPane.verticalScrollBarPolicy,
                    )
                    assertFalse(activeOverlay.showingEmptyState)
                    val initialTopY = activeOverlay.dialog.y
                    val fullHeight = activeOverlay.dialog.height

                    // 2. Filter to 2 windows ("Window 01" and "Window 02" via "Window 0") -> shrinks, top Y stays anchored
                    val filteredTwo = runBlocking {
                        coordinator.submitAndAwait(SwitcherIntent.SetQuery("AlphaSubset"))
                    }
                    assertEquals(2, filteredTwo.matches.size)
                    SwingUtilities.invokeAndWait { activeOverlay.render(filteredTwo) }

                    assertTrue(activeOverlay.dialog.height < fullHeight)
                    assertEquals(initialTopY, activeOverlay.dialog.y, "Top edge must stay anchored while filtering")
                    assertFalse(activeOverlay.showingEmptyState)

                    // 3. Filter to 0 windows -> compact 1-row empty state, top Y still anchored
                    val filteredZero = runBlocking {
                        coordinator.submitAndAwait(SwitcherIntent.SetQuery("NoWindowMatchesThisQuery"))
                    }
                    assertTrue(filteredZero.matches.isEmpty())
                    SwingUtilities.invokeAndWait { activeOverlay.render(filteredZero) }

                    assertTrue(activeOverlay.showingEmptyState)
                    assertEquals(SwitcherOverlay.EMPTY_STATE_TEXT, activeOverlay.emptyStateLabel.text)
                    assertTrue(activeOverlay.dialog.height < fullHeight)
                    assertEquals(initialTopY, activeOverlay.dialog.y)

                    // 4. Clear query -> restores all 14 windows and height, then apply 30% max height config live
                    val cleared = runBlocking {
                        coordinator.submitAndAwait(SwitcherIntent.SetQuery(""))
                    }
                    SwingUtilities.invokeAndWait {
                        activeOverlay.render(cleared)
                        assertEquals(fullHeight, activeOverlay.dialog.height)

                        activeOverlay.updateConfigAndTheme(
                            config = SwitcherConfig(maxOverlayHeightPercent = 30),
                            palette = ThemeManager.DARK_PALETTE,
                        )
                    }
                    assertTrue(activeOverlay.dialog.height <= (workArea.height * 30) / 100)
                    assertEquals(
                        ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                        activeOverlay.scrollPane.verticalScrollBarPolicy,
                    )
                } finally {
                    overlay?.let { created ->
                        SwingUtilities.invokeAndWait { created.dispose() }
                    }
                }
            }
        }
    }

    @Test
    fun `SwitcherOverlay caps height at 75 percent of screen and enables vertical scrollbar when 30 windows are open`() {
        assumeFalse(GraphicsEnvironment.isHeadless())

        val workArea = Rectangle(-32_000, -32_000, 1920, 1080)
        val sandbox = SandboxWindowSystem(
            initialWindows = buildWindows(count = 30),
            workArea = workArea,
        )

        SwitcherCoordinator(
            windowCatalog = sandbox,
            windowControl = sandbox,
        ).use { coordinator ->
            SyntheticWindowIconPort().use { iconPort ->
                var overlay: SwitcherOverlay? = null
                try {
                    SwingUtilities.invokeAndWait {
                        overlay = SwitcherOverlay(
                            coordinator = coordinator,
                            iconPort = iconPort,
                            workAreaNormalizer = { it },
                        )
                    }
                    val activeOverlay = requireNotNull(overlay)

                    val opened = runBlocking {
                        coordinator.submitAndAwait(SwitcherIntent.ShowInteractive)
                    }
                    SwingUtilities.invokeAndWait { activeOverlay.render(opened) }

                    val maxAllowedHeight = (workArea.height * SwitcherConfig.DEFAULT_MAX_OVERLAY_HEIGHT_PERCENT) / 100
                    assertTrue(
                        activeOverlay.dialog.height <= maxAllowedHeight,
                        "Expected dialog height (${activeOverlay.dialog.height}) <= $maxAllowedHeight",
                    )
                    assertEquals(
                        ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                        activeOverlay.scrollPane.verticalScrollBarPolicy,
                    )
                } finally {
                    overlay?.let { created ->
                        SwingUtilities.invokeAndWait { created.dispose() }
                    }
                }
            }
        }
    }

    private fun buildWindows(count: Int): List<WindowInfo> = (1..count).map { index ->
        val tag = if (index <= 2) "AlphaSubset" else "BetaGroup"
        WindowInfo(
            hwnd = WindowHandle(2000L + index),
            title = "Window $index - $tag",
            processName = "app$index",
            exePath = "C:\\Apps\\app$index.exe",
            zOrder = index - 1,
            pid = 5000 + index,
            isMinimized = false,
            monitorId = "Mon 1",
        )
    }
}
