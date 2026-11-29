package com.michibaum.kwswitcher.core.ui.settings

import com.michibaum.kwswitcher.core.config.ConfigRepository
import com.michibaum.kwswitcher.core.config.SwitcherConfig
import com.michibaum.kwswitcher.core.domain.WindowInfo
import com.michibaum.kwswitcher.core.port.WindowCatalogPort
import com.michibaum.kwswitcher.core.port.WindowIconPort
import com.michibaum.kwswitcher.core.sandbox.SyntheticWindowIconPort
import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.IOException
import javax.swing.SwingUtilities

private val logger = KotlinLogging.logger {}

/**
 * Coordinates the single-instance lifecycle of [SettingsDialog], background window enumeration
 * for the ignore-rule picker, and off-EDT [ConfigRepository] persistence (`FR-9`).
 */
class SettingsWindowController(
    private val configRepository: ConfigRepository,
    private val activeConfigProvider: () -> SwitcherConfig,
    private val defaultConfig: SwitcherConfig = SwitcherConfig(),
    private val windowCatalog: WindowCatalogPort,
    private val iconPort: WindowIconPort = SyntheticWindowIconPort(),
    private val onConfigSaved: (SwitcherConfig) -> Unit,
    private val backgroundExecutor: (Runnable) -> Unit = { task -> Thread.ofVirtual().start(task) },
    private val uiExecutor: (Runnable) -> Unit = { task ->
        if (SwingUtilities.isEventDispatchThread()) task.run() else SwingUtilities.invokeLater(task)
    },
) : AutoCloseable {

    internal var activeDialog: SettingsDialog? = null

    /**
     * Opens a new [SettingsDialog] initialized from [activeConfigProvider], or brings the
     * existing open window to the foreground without discarding unsaved draft edits.
     */
    fun showOrFocus() {
        uiExecutor(
            Runnable {
                val existing = activeDialog
                if (existing != null && existing.isWindowVisible) {
                    existing.showOrFocus()
                    return@Runnable
                }
                existing?.dispose()

                val created = SettingsDialog(
                    initialConfig = activeConfigProvider(),
                    defaultConfig = defaultConfig,
                    configPath = configRepository.configPath,
                    windowLoader = ::loadWindowsAsync,
                    iconPort = iconPort,
                    onSave = ::persistConfigAsync,
                )
                activeDialog = created
                backgroundExecutor(
                    Runnable {
                        val workArea = windowCatalog.getActiveMonitorWorkArea()
                        uiExecutor(
                            Runnable {
                                if (activeDialog === created) {
                                    created.showOrFocus(workArea)
                                }
                            },
                        )
                    },
                )
            },
        )
    }

    /**
     * Refreshes component tree UI when the application theme changes while Settings is open.
     */
    fun refreshTheme() {
        uiExecutor(
            Runnable {
                activeDialog?.takeIf { it.isWindowVisible }?.let { dialog ->
                    SwingUtilities.updateComponentTreeUI(dialog.frame)
                }
            },
        )
    }

    private fun loadWindowsAsync(onLoaded: (List<WindowInfo>) -> Unit) {
        backgroundExecutor(
            Runnable {
                val windows = windowCatalog.enumerateOpenWindows()
                uiExecutor(Runnable { onLoaded(windows) })
            },
        )
    }

    private fun persistConfigAsync(validatedConfig: SwitcherConfig, onSuccess: () -> Unit, onError: (String) -> Unit) {
        backgroundExecutor(
            Runnable {
                try {
                    configRepository.save(validatedConfig)
                    logger.info { "Saved updated configuration from Settings UI to ${configRepository.configPath}" }
                    uiExecutor(
                        Runnable {
                            onSuccess()
                            activeDialog = null
                            onConfigSaved(validatedConfig)
                        },
                    )
                } catch (e: IOException) {
                    val msg = "Failed saving configuration to ${configRepository.configPath}: ${e.message}"
                    logger.warn(e) { msg }
                    uiExecutor(Runnable { onError(msg) })
                }
            },
        )
    }

    override fun close() {
        uiExecutor(
            Runnable {
                activeDialog?.dispose()
                activeDialog = null
            },
        )
    }
}
