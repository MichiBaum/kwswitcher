package com.michibaum.kwswitcher.core.ui.settings

import com.formdev.flatlaf.FlatClientProperties
import com.michibaum.kwswitcher.core.config.SettingsValidator
import com.michibaum.kwswitcher.core.config.SwitcherConfig
import com.michibaum.kwswitcher.core.domain.WindowInfo
import com.michibaum.kwswitcher.core.port.WindowIconPort
import com.michibaum.kwswitcher.core.sandbox.SyntheticWindowIconPort
import java.awt.BorderLayout
import java.awt.Color
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridLayout
import javax.swing.BorderFactory
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities

/**
 * Form panel for editing `ignoredProcesses` and `ignoredTitlePatterns`,
 * including an "Add from Open Windows..." helper dialog.
 */
class IgnoreRulesPanel(
    private val windowLoader: ((List<WindowInfo>) -> Unit) -> Unit = { callback -> callback(emptyList()) },
    private val iconPort: WindowIconPort = SyntheticWindowIconPort(),
    private val onChanged: () -> Unit = {},
) : JPanel(BorderLayout(0, 10)) {

    private var suppressEvents: Boolean = false

    internal val pickOpenWindowButton = JButton("Add from Open Windows...")

    internal val processListModel = DefaultListModel<String>()
    internal val processList = JList(processListModel).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
    }
    internal val processInputField = JTextField().apply {
        putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "e.g. Spotify.exe")
    }
    internal val addProcessButton = JButton("Add")
    internal val removeProcessButton = JButton("Remove").apply { isEnabled = false }

    internal val patternListModel = DefaultListModel<String>()
    internal val patternList = JList(patternListModel).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
    }
    internal val patternInputField = JTextField().apply {
        putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "e.g. ^Picture-in-Picture$")
    }
    internal val addPatternButton = JButton("Add")
    internal val removePatternButton = JButton("Remove").apply { isEnabled = false }
    internal val patternInputErrorLabel = JLabel(" ").apply {
        foreground = ERROR_FOREGROUND
        font = font.deriveFont(Font.PLAIN, 12f)
    }

    init {
        border = BorderFactory.createEmptyBorder(14, 16, 14, 16)
        add(buildHeaderBar(), BorderLayout.NORTH)
        val splitGrid = JPanel(GridLayout(2, 1, 0, 12)).apply {
            add(buildProcessSection())
            add(buildPatternSection())
        }
        add(splitGrid, BorderLayout.CENTER)
        wireHandlers()
    }

    fun loadFrom(config: SwitcherConfig) {
        suppressEvents = true
        try {
            processListModel.clear()
            for (proc in config.ignoredProcesses) {
                processListModel.addElement(proc)
            }
            patternListModel.clear()
            for (pattern in config.ignoredTitlePatterns) {
                patternListModel.addElement(pattern)
            }
            processInputField.text = ""
            patternInputField.text = ""
            patternInputErrorLabel.text = " "
        } finally {
            suppressEvents = false
        }
    }

    fun applyTo(base: SwitcherConfig): SwitcherConfig = base.copy(
        ignoredProcesses = (0 until processListModel.size()).map { processListModel.getElementAt(it) },
        ignoredTitlePatterns = (0 until patternListModel.size()).map { patternListModel.getElementAt(it) },
    )

    fun addProcessEntry(rawProcess: String): Boolean {
        val formatted = SettingsValidator.formatProcessIgnoreEntry(rawProcess)
        if (formatted.isEmpty()) {
            return false
        }
        val targetStem = formatted.removeSuffix(".exe").lowercase()
        for (i in 0 until processListModel.size()) {
            val existing = processListModel.getElementAt(i)
            val existingStem = existing.trim().removeSuffix(".exe").removeSuffix(".EXE").lowercase()
            if (existingStem == targetStem) {
                processList.selectedIndex = i
                return false
            }
        }
        processListModel.addElement(formatted)
        processList.selectedIndex = processListModel.size() - 1
        notifyChanged()
        return true
    }

    fun addTitlePattern(rawPattern: String): Boolean {
        val trimmed = rawPattern.trim()
        if (trimmed.isEmpty()) {
            return false
        }
        for (i in 0 until patternListModel.size()) {
            if (patternListModel.getElementAt(i) == trimmed) {
                patternList.selectedIndex = i
                return false
            }
        }
        patternListModel.addElement(trimmed)
        patternList.selectedIndex = patternListModel.size() - 1
        notifyChanged()
        return true
    }

    internal fun removeSelectedProcess() {
        val idx = processList.selectedIndex
        if (idx >= 0) {
            processListModel.remove(idx)
            if (!processListModel.isEmpty) {
                processList.selectedIndex = idx.coerceAtMost(processListModel.size() - 1)
            }
            notifyChanged()
        }
    }

    internal fun removeSelectedPattern() {
        val idx = patternList.selectedIndex
        if (idx >= 0) {
            patternListModel.remove(idx)
            if (!patternListModel.isEmpty) {
                patternList.selectedIndex = idx.coerceAtMost(patternListModel.size() - 1)
            }
            notifyChanged()
        }
    }

    private fun buildHeaderBar(): JPanel = JPanel(BorderLayout(8, 0)).apply {
        add(
            JLabel("Windows matching any process or title regex below are hidden from the switcher."),
            BorderLayout.CENTER,
        )
        add(pickOpenWindowButton, BorderLayout.EAST)
    }

    private fun buildProcessSection(): JPanel {
        val inputRow = JPanel(BorderLayout(6, 0)).apply {
            add(processInputField, BorderLayout.CENTER)
            val buttons = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
                add(addProcessButton)
                add(removeProcessButton)
            }
            add(buttons, BorderLayout.EAST)
        }
        return JPanel(BorderLayout(0, 6)).apply {
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder("Ignored Processes (Case-Insensitive .exe Name)"),
                BorderFactory.createEmptyBorder(4, 8, 8, 8),
            )
            add(JScrollPane(processList), BorderLayout.CENTER)
            add(inputRow, BorderLayout.SOUTH)
        }
    }

    private fun buildPatternSection(): JPanel {
        val inputRow = JPanel(BorderLayout(6, 0)).apply {
            add(patternInputField, BorderLayout.CENTER)
            val buttons = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
                add(addPatternButton)
                add(removePatternButton)
            }
            add(buttons, BorderLayout.EAST)
        }
        val southStack = JPanel(BorderLayout(0, 2)).apply {
            add(inputRow, BorderLayout.NORTH)
            add(patternInputErrorLabel, BorderLayout.SOUTH)
        }
        return JPanel(BorderLayout(0, 6)).apply {
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder("Ignored Title Patterns (Case-Insensitive Regex)"),
                BorderFactory.createEmptyBorder(4, 8, 6, 8),
            )
            add(JScrollPane(patternList), BorderLayout.CENTER)
            add(southStack, BorderLayout.SOUTH)
        }
    }

    private fun wireHandlers() {
        processList.addListSelectionListener { removeProcessButton.isEnabled = processList.selectedIndex >= 0 }
        patternList.addListSelectionListener { removePatternButton.isEnabled = patternList.selectedIndex >= 0 }

        addProcessButton.addActionListener { handleAddProcessClicked() }
        processInputField.addActionListener { handleAddProcessClicked() }
        removeProcessButton.addActionListener { removeSelectedProcess() }

        addPatternButton.addActionListener { handleAddPatternClicked() }
        patternInputField.addActionListener { handleAddPatternClicked() }
        removePatternButton.addActionListener { removeSelectedPattern() }

        pickOpenWindowButton.addActionListener { openWindowPicker() }
    }

    internal fun handleAddProcessClicked() {
        if (addProcessEntry(processInputField.text)) {
            processInputField.text = ""
        }
    }

    internal fun handleAddPatternClicked() {
        val raw = patternInputField.text.trim()
        val error = SettingsValidator.validateRegexPattern(raw)
        if (error != null) {
            patternInputErrorLabel.text = error
            return
        }
        patternInputErrorLabel.text = " "
        addTitlePattern(raw)
        patternInputField.text = ""
    }

    private fun openWindowPicker() {
        val owner = SwingUtilities.getWindowAncestor(this)
        val picker = OpenWindowIgnorePickerDialog(
            owner = owner,
            windowLoader = windowLoader,
            iconPort = iconPort,
            onAddProcess = ::addProcessEntry,
            onAddTitlePattern = ::addTitlePattern,
        )
        picker.showDialog()
    }

    private fun notifyChanged() {
        if (!suppressEvents) {
            onChanged()
        }
    }

    private companion object {
        val ERROR_FOREGROUND = Color(0xDC, 0x26, 0x26)
    }
}
