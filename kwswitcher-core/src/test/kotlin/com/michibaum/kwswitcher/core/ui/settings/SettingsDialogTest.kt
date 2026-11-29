package com.michibaum.kwswitcher.core.ui.settings

import com.michibaum.kwswitcher.core.config.ConfigRepository
import com.michibaum.kwswitcher.core.config.HotkeyConfig
import com.michibaum.kwswitcher.core.config.SwitcherConfig
import com.michibaum.kwswitcher.core.config.ThemeOption
import com.michibaum.kwswitcher.core.domain.OverlayConstants
import com.michibaum.kwswitcher.core.domain.WindowHandle
import com.michibaum.kwswitcher.core.domain.WindowInfo
import com.michibaum.kwswitcher.core.sandbox.SandboxWindowSystem
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.io.TempDir
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SettingsDialogTest {

    @Test
    fun `SettingsDialog edits draft validates collisions resets defaults and handles Cancel vs Save`() {
        assumeFalse(GraphicsEnvironment.isHeadless())

        val initial = SwitcherConfig(
            hotkey = HotkeyConfig(modifier = "ALT", triggerKey = "TAB", reverseModifier = "SHIFT"),
            theme = ThemeOption.SYSTEM,
            showMonitorBadge = true,
            showMinimizedBadge = true,
        )
        val devDefaults = SwitcherConfig(
            hotkey = HotkeyConfig(modifier = "ALT", triggerKey = "SPACE", reverseModifier = "SHIFT"),
            theme = ThemeOption.DARK,
            maxOverlayHeightPercent = 80,
            showMonitorBadge = false,
            showMinimizedBadge = true,
        )
        var savedConfig: SwitcherConfig? = null
        var simulateSaveFailure = false
        var allowDiscard = false

        var dialog: SettingsDialog? = null
        try {
            SwingUtilities.invokeAndWait {
                dialog = SettingsDialog(
                    initialConfig = initial,
                    defaultConfig = devDefaults,
                    configPath = Path.of("C:/temp/config.json"),
                    onSave = { validated, onSuccess, onError ->
                        if (simulateSaveFailure) {
                            onError("Disk full")
                        } else {
                            savedConfig = validated
                            onSuccess()
                        }
                    },
                    confirmDiscardChanges = { allowDiscard },
                )
            }
            val active = assertNotNull(dialog)

            SwingUtilities.invokeAndWait {
                assertFalse(active.hasUnsavedChanges())
                assertEquals(75, active.generalPanel.maxHeightPercentSpinner.value)
                assertTrue(active.saveButton.isEnabled)
                assertTrue(active.statusLabel.text.contains("config.json"))

                // Colliding primary & reverse modifier disables Save
                active.generalPanel.modifierCombo.selectedItem = "CTRL"
                active.generalPanel.reverseModifierCombo.selectedItem = "CTRL"
                assertFalse(active.saveButton.isEnabled)
                assertTrue(active.statusLabel.text.contains("CTRL"))

                // Fix modifier & edit maxHeightPercentSpinner -> Save re-enabled
                active.generalPanel.reverseModifierCombo.selectedItem = "SHIFT"
                active.generalPanel.triggerKeyCombo.selectedItem = "K"
                active.generalPanel.themeCombo.selectedItem = ThemeOption.LIGHT
                active.generalPanel.maxHeightPercentSpinner.value = 65
                active.generalPanel.showMonitorBadgeCheckbox.isSelected = false
                assertTrue(active.saveButton.isEnabled)
                assertTrue(active.hasUnsavedChanges())
                assertEquals(65, active.buildDraftConfig().maxOverlayHeightPercent)

                // Cancel when confirmDiscardChanges returns false keeps draft intact
                active.showOrFocus(Rectangle(-32000, -32000, 800, 600))
                assertTrue(active.isWindowVisible)
                allowDiscard = false
                active.handleCancelRequested()
                assertTrue(active.isWindowVisible)

                // Reset to Defaults loads devDefaults (including maxOverlayHeightPercent = 80)
                active.handleResetToDefaults()
                assertEquals("SPACE", active.generalPanel.triggerKeyCombo.selectedItem)
                assertEquals(ThemeOption.DARK, active.generalPanel.themeCombo.selectedItem)
                assertEquals(80, active.generalPanel.maxHeightPercentSpinner.value)
                assertFalse(active.generalPanel.showMonitorBadgeCheckbox.isSelected)

                // Add ignore rules and test regex validation in IgnoreRulesPanel
                active.ignoreRulesPanel.processInputField.text = "Spotify"
                active.ignoreRulesPanel.handleAddProcessClicked()
                assertEquals("", active.ignoreRulesPanel.processInputField.text)
                assertTrue(active.buildDraftConfig().ignoredProcesses.contains("Spotify.exe"))

                active.ignoreRulesPanel.patternInputField.text = "[unclosed"
                active.ignoreRulesPanel.handleAddPatternClicked()
                assertTrue(active.ignoreRulesPanel.patternInputErrorLabel.text.contains("Invalid regex"))

                active.ignoreRulesPanel.patternInputField.text = "^Picture-in-Picture$"
                active.ignoreRulesPanel.handleAddPatternClicked()
                assertTrue(active.buildDraftConfig().ignoredTitlePatterns.contains("^Picture-in-Picture$"))

                // Simulated save failure keeps dialog open and shows error message
                simulateSaveFailure = true
                active.handleSaveRequested()
                assertTrue(active.isWindowVisible)
                assertTrue(active.statusLabel.text.contains("Disk full"))
                assertNull(savedConfig)

                // Successful save persists normalized config and closes window
                simulateSaveFailure = false
                active.handleSaveRequested()
                assertFalse(active.isWindowVisible)
            }

            val persisted = assertNotNull(savedConfig)
            assertEquals("SPACE", persisted.hotkey.triggerKey)
            assertEquals(ThemeOption.DARK, persisted.theme)
            assertEquals(80, persisted.maxOverlayHeightPercent)
            assertTrue(persisted.ignoredProcesses.contains("Spotify.exe"))
            assertTrue(persisted.ignoredTitlePatterns.contains("^Picture-in-Picture$"))
        } finally {
            dialog?.let { created -> SwingUtilities.invokeAndWait { created.dispose() } }
        }
    }

    @Test
    fun `OpenWindowIgnorePickerDialog filters open windows excludes switcher windows and adds rules`() {
        assumeFalse(GraphicsEnvironment.isHeadless())

        val openWindows = SandboxWindowSystem.defaultSampleWindows().take(2) + listOf(
            WindowInfo(
                hwnd = WindowHandle(9001L),
                title = OverlayConstants.OVERLAY_WINDOW_TITLE,
                processName = "kwswitcher",
                exePath = "C:/kwswitcher.exe",
                zOrder = 2,
                pid = 999,
            ),
            WindowInfo(
                hwnd = WindowHandle(9002L),
                title = OverlayConstants.SETTINGS_WINDOW_TITLE,
                processName = "kwswitcher",
                exePath = "C:/kwswitcher.exe",
                zOrder = 3,
                pid = 999,
            ),
        )
        val addedProcesses = mutableListOf<String>()
        val addedPatterns = mutableListOf<String>()

        var picker: OpenWindowIgnorePickerDialog? = null
        try {
            SwingUtilities.invokeAndWait {
                picker = OpenWindowIgnorePickerDialog(
                    owner = null,
                    windowLoader = { cb -> cb(openWindows) },
                    onAddProcess = { addedProcesses.add(it) },
                    onAddTitlePattern = { addedPatterns.add(it) },
                    modal = false,
                )
            }
            val activePicker = assertNotNull(picker)

            SwingUtilities.invokeAndWait {
                // Switcher's own windows are excluded automatically
                assertEquals(2, activePicker.listModel.size())

                activePicker.filterField.text = "firefox"
                assertEquals(1, activePicker.listModel.size())
                assertEquals("firefox", activePicker.windowList.selectedValue.processName)

                activePicker.addSelectedProcess()
                activePicker.addSelectedExactTitle()
                assertEquals(listOf("firefox.exe"), addedProcesses)
                assertEquals(1, addedPatterns.size)
                assertTrue(addedPatterns.single().startsWith("^") && addedPatterns.single().endsWith("$"))
            }
        } finally {
            picker?.let { created -> SwingUtilities.invokeAndWait { created.dispose() } }
        }
    }

    @Test
    fun `SettingsWindowController enforces single instance persists to ConfigRepository and closes cleanly`(
        @TempDir tempDir: Path,
    ) {
        assumeFalse(GraphicsEnvironment.isHeadless())

        val configFile = tempDir.resolve("config.json")
        val repo = ConfigRepository(configPath = configFile)
        val activeConfig = AtomicReference(repo.loadOrCreate())
        val sandbox = SandboxWindowSystem(workArea = Rectangle(-32000, -32000, 800, 600))
        val savedCallbacks = mutableListOf<SwitcherConfig>()

        SettingsWindowController(
            configRepository = repo,
            activeConfigProvider = { activeConfig.get() },
            windowCatalog = sandbox,
            onConfigSaved = { saved ->
                activeConfig.set(saved)
                savedCallbacks.add(saved)
            },
            backgroundExecutor = { it.run() },
            uiExecutor = { task ->
                if (SwingUtilities.isEventDispatchThread()) task.run() else SwingUtilities.invokeAndWait(task)
            },
        ).use { controller ->
            controller.showOrFocus()
            val firstDialog = assertNotNull(controller.activeDialog)
            assertTrue(firstDialog.isWindowVisible)

            // Mutate draft and call showOrFocus() again -> reuses same open dialog without losing draft edits
            SwingUtilities.invokeAndWait {
                firstDialog.generalPanel.triggerKeyCombo.selectedItem = "BACKTICK"
            }
            controller.showOrFocus()
            assertSame(firstDialog, controller.activeDialog)
            SwingUtilities.invokeAndWait {
                assertEquals("BACKTICK", firstDialog.generalPanel.triggerKeyCombo.selectedItem)
            }

            controller.refreshTheme()

            // Save writes to disk via ConfigRepository and clears activeDialog
            SwingUtilities.invokeAndWait {
                firstDialog.handleSaveRequested()
            }
            assertNull(controller.activeDialog)
            assertEquals(1, savedCallbacks.size)
            assertEquals("BACKTICK", repo.loadOrCreate().hotkey.triggerKey)
        }
    }
}
