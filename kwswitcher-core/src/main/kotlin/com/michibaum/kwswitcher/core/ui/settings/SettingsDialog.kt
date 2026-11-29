package com.michibaum.kwswitcher.core.ui.settings

import com.michibaum.kwswitcher.core.config.SettingsValidator
import com.michibaum.kwswitcher.core.config.SwitcherConfig
import com.michibaum.kwswitcher.core.domain.OverlayConstants
import com.michibaum.kwswitcher.core.domain.WindowInfo
import com.michibaum.kwswitcher.core.port.WindowIconPort
import com.michibaum.kwswitcher.core.sandbox.SyntheticWindowIconPort
import com.michibaum.kwswitcher.core.ui.AppIconLoader
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Frame
import java.awt.Rectangle
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.nio.file.Path
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JTabbedPane
import javax.swing.KeyStroke
import javax.swing.UIManager
import javax.swing.WindowConstants

/**
 * Top-level Settings window editing an in-memory [SwitcherConfig] draft with
 * validation, Reset to Defaults, Cancel, and explicit Save (`FR-9`).
 */
class SettingsDialog(
    initialConfig: SwitcherConfig,
    private val defaultConfig: SwitcherConfig = SwitcherConfig(),
    private val configPath: Path? = null,
    windowLoader: ((List<WindowInfo>) -> Unit) -> Unit = { callback -> callback(emptyList()) },
    iconPort: WindowIconPort = SyntheticWindowIconPort(),
    private val onSave: (
        validatedConfig: SwitcherConfig,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    private val confirmDiscardChanges: (JFrame) -> Boolean = Companion::defaultConfirmDiscard,
) {

    private var baselineConfig: SwitcherConfig = SettingsValidator.validate(initialConfig).normalizedConfig
    private var saveErrorMessage: String? = null

    internal val generalPanel = GeneralSettingsPanel(onChanged = ::onDraftEdited)
    internal val ignoreRulesPanel = IgnoreRulesPanel(
        windowLoader = windowLoader,
        iconPort = iconPort,
        onChanged = ::onDraftEdited,
    )
    internal val tabbedPane = JTabbedPane().apply {
        addTab("General", generalPanel)
        addTab("Ignore Rules", ignoreRulesPanel)
    }

    internal val statusLabel = JLabel()
    internal val resetDefaultsButton = JButton("Reset to Defaults")
    internal val cancelButton = JButton("Cancel")
    internal val saveButton = JButton("Save")

    internal val frame = JFrame(OverlayConstants.SETTINGS_WINDOW_TITLE).apply {
        defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        iconImages = AppIconLoader.icons
        contentPane = buildRootPanel()
        minimumSize = Dimension(560, 480)
        preferredSize = Dimension(620, 550)
        rootPane.defaultButton = saveButton
        pack()
        setLocationRelativeTo(null)
    }

    val isWindowVisible: Boolean
        get() = frame.isVisible

    init {
        wireWindowAndButtonHandlers()
        loadConfig(initialConfig)
    }

    fun loadConfig(config: SwitcherConfig) {
        baselineConfig = SettingsValidator.validate(config).normalizedConfig
        saveErrorMessage = null
        generalPanel.loadFrom(config)
        ignoreRulesPanel.loadFrom(config)
        refreshValidationBanner()
    }

    fun buildDraftConfig(): SwitcherConfig {
        val withGeneral = generalPanel.applyTo(baselineConfig)
        return ignoreRulesPanel.applyTo(withGeneral)
    }

    fun hasUnsavedChanges(): Boolean {
        val currentValidation = SettingsValidator.validate(buildDraftConfig())
        return !currentValidation.isValid || currentValidation.normalizedConfig != baselineConfig
    }

    fun showOrFocus(workArea: Rectangle? = null) {
        if (!frame.isVisible) {
            if (workArea != null && workArea.width > 0 && workArea.height > 0) {
                val x = workArea.x + (workArea.width - frame.width) / 2
                val y = workArea.y + (workArea.height - frame.height) / 2
                frame.setLocation(x, y)
            } else {
                frame.setLocationRelativeTo(null)
            }
            frame.isVisible = true
        }
        if ((frame.extendedState and Frame.ICONIFIED) != 0) {
            frame.extendedState = frame.extendedState and Frame.ICONIFIED.inv()
        }
        frame.toFront()
        frame.requestFocus()
    }

    fun dispose() {
        frame.dispose()
    }

    internal fun handleResetToDefaults() {
        saveErrorMessage = null
        generalPanel.loadFrom(defaultConfig)
        ignoreRulesPanel.loadFrom(defaultConfig)
        refreshValidationBanner()
    }

    internal fun handleCancelRequested() {
        if (hasUnsavedChanges() && !confirmDiscardChanges(frame)) {
            return
        }
        frame.isVisible = false
        frame.dispose()
    }

    internal fun handleSaveRequested() {
        val validation = SettingsValidator.validate(buildDraftConfig())
        if (!validation.isValid) {
            saveErrorMessage = null
            refreshValidationBanner()
            return
        }
        saveButton.isEnabled = false
        onSave(
            validation.normalizedConfig,
            {
                baselineConfig = validation.normalizedConfig
                saveErrorMessage = null
                frame.isVisible = false
                frame.dispose()
            },
            { errorMsg ->
                saveErrorMessage = errorMsg
                refreshValidationBanner()
            },
        )
    }

    private fun onDraftEdited() {
        saveErrorMessage = null
        refreshValidationBanner()
    }

    private fun refreshValidationBanner() {
        val validation = SettingsValidator.validate(buildDraftConfig())
        val activeError = validation.errors.firstOrNull() ?: saveErrorMessage
        saveButton.isEnabled = validation.isValid
        if (activeError != null) {
            statusLabel.foreground = ERROR_FOREGROUND
            statusLabel.text = activeError
        } else {
            statusLabel.foreground = UIManager.getColor("Label.disabledForeground") ?: Color.GRAY
            statusLabel.text = configPath?.let { "Config file: $it" } ?: " "
        }
    }

    private fun buildRootPanel(): JPanel {
        val leftActions = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            add(resetDefaultsButton)
        }
        val rightActions = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
            add(cancelButton)
            add(saveButton)
        }
        val buttonRow = JPanel(BorderLayout()).apply {
            add(leftActions, BorderLayout.WEST)
            add(rightActions, BorderLayout.EAST)
        }
        val footer = JPanel(BorderLayout(0, 8)).apply {
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Component.borderColor") ?: Color.GRAY),
                BorderFactory.createEmptyBorder(10, 16, 12, 16),
            )
            add(statusLabel, BorderLayout.NORTH)
            add(buttonRow, BorderLayout.SOUTH)
        }
        return JPanel(BorderLayout()).apply {
            add(tabbedPane, BorderLayout.CENTER)
            add(footer, BorderLayout.SOUTH)
        }
    }

    private fun wireWindowAndButtonHandlers() {
        resetDefaultsButton.addActionListener { handleResetToDefaults() }
        cancelButton.addActionListener { handleCancelRequested() }
        saveButton.addActionListener { handleSaveRequested() }

        frame.addWindowListener(object : WindowAdapter() {
            override fun windowClosing(e: WindowEvent?) {
                handleCancelRequested()
            }
        })

        frame.rootPane.registerKeyboardAction(
            { handleCancelRequested() },
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW,
        )
    }

    companion object {
        private val ERROR_FOREGROUND = Color(0xDC, 0x26, 0x26)

        internal fun defaultConfirmDiscard(parent: JFrame): Boolean {
            val choice = JOptionPane.showConfirmDialog(
                parent,
                "Discard unsaved configuration changes?",
                "Unsaved Changes",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE,
            )
            return choice == JOptionPane.YES_OPTION
        }
    }
}
