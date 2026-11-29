package com.michibaum.kwswitcher.core.ui.settings

import com.formdev.flatlaf.FlatClientProperties
import com.michibaum.kwswitcher.core.config.SettingsValidator
import com.michibaum.kwswitcher.core.domain.OverlayConstants
import com.michibaum.kwswitcher.core.domain.WindowInfo
import com.michibaum.kwswitcher.core.port.WindowIconPort
import com.michibaum.kwswitcher.core.sandbox.SyntheticWindowIconPort
import com.michibaum.kwswitcher.core.ui.AppIconLoader
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dialog
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Window
import java.awt.event.KeyEvent
import javax.swing.BorderFactory
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Dialog allowing users to inspect currently open desktop windows and add their process name (`.exe`)
 * or anchored exact window title (`^...$`) directly to the draft ignore lists.
 */
class OpenWindowIgnorePickerDialog(
    owner: Window?,
    private val windowLoader: ((List<WindowInfo>) -> Unit) -> Unit,
    private val iconPort: WindowIconPort = SyntheticWindowIconPort(),
    private val onAddProcess: (String) -> Boolean,
    private val onAddTitlePattern: (String) -> Boolean,
    modal: Boolean = true,
) {

    private var allWindows: List<WindowInfo> = emptyList()
    internal val listModel = DefaultListModel<WindowInfo>()

    internal val filterField = JTextField().apply {
        putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Filter open windows by title or process...")
        putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true)
    }

    internal val refreshButton = JButton("Refresh")
    internal val ignoreProcessButton = JButton("Ignore Process (.exe)").apply { isEnabled = false }
    internal val ignoreTitleButton = JButton("Ignore Exact Title (^...$)").apply { isEnabled = false }
    internal val closeButton = JButton("Close")
    internal val statusLabel = JLabel("Select a window below to add an ignore rule.")

    internal val windowList = JList(listModel).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        fixedCellHeight = 32
        cellRenderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?,
                value: Any?,
                index: Int,
                isSelected: Boolean,
                cellHasFocus: Boolean,
            ): Component {
                val label = super.getListCellRendererComponent(
                    list,
                    value,
                    index,
                    isSelected,
                    cellHasFocus,
                ) as JLabel
                val win = value as? WindowInfo ?: return label
                val procLabel = win.processName.ifBlank { "unknown" }
                label.text = "${win.title}   [$procLabel]"
                label.icon = iconPort.getIconOrDefault(win) { list?.repaint() }
                label.border = BorderFactory.createEmptyBorder(4, 8, 4, 8)
                return label
            }
        }
    }

    internal val dialog = JDialog(
        owner,
        "Add Ignore Rule from Open Windows",
        if (modal) Dialog.ModalityType.DOCUMENT_MODAL else Dialog.ModalityType.MODELESS,
    ).apply {
        iconImages = AppIconLoader.icons
        contentPane = buildRootPanel()
        preferredSize = Dimension(620, 420)
        pack()
        setLocationRelativeTo(owner)
    }

    init {
        wireHandlers()
        reloadOpenWindows()
    }

    fun showDialog() {
        dialog.isVisible = true
    }

    fun dispose() {
        dialog.dispose()
    }

    internal fun reloadOpenWindows() {
        refreshButton.isEnabled = false
        statusLabel.text = "Loading open windows..."
        windowLoader { loaded ->
            allWindows = loaded.filterNot { win ->
                win.title == OverlayConstants.OVERLAY_WINDOW_TITLE ||
                    win.title == OverlayConstants.SETTINGS_WINDOW_TITLE
            }
            refreshButton.isEnabled = true
            applyFilter()
            statusLabel.text = if (allWindows.isEmpty()) {
                "No eligible open windows found."
            } else {
                "Showing ${listModel.size()} of ${allWindows.size} open window(s)."
            }
        }
    }

    internal fun applyFilter() {
        val query = filterField.text.trim().lowercase()
        val filtered = if (query.isEmpty()) {
            allWindows
        } else {
            allWindows.filter { win ->
                win.title.lowercase().contains(query) || win.processName.lowercase().contains(query)
            }
        }
        listModel.clear()
        for (item in filtered) {
            listModel.addElement(item)
        }
        if (!listModel.isEmpty) {
            windowList.selectedIndex = 0
        }
        updateActionButtons()
    }

    internal fun addSelectedProcess() {
        val selected = windowList.selectedValue ?: return
        val entry = SettingsValidator.formatProcessIgnoreEntry(selected.processName)
        if (entry.isEmpty()) {
            statusLabel.text = "Selected window does not expose a process name."
            return
        }
        val added = onAddProcess(entry)
        statusLabel.text = if (added) {
            "Added '$entry' to ignored processes."
        } else {
            "'$entry' is already in ignored processes."
        }
    }

    internal fun addSelectedExactTitle() {
        val selected = windowList.selectedValue ?: return
        val pattern = SettingsValidator.escapeExactTitleRegex(selected.title)
        val added = onAddTitlePattern(pattern)
        statusLabel.text = if (added) {
            "Added '$pattern' to ignored title patterns."
        } else {
            "'$pattern' is already in ignored title patterns."
        }
    }

    private fun buildRootPanel(): JPanel {
        val topBar = JPanel(BorderLayout(8, 0)).apply {
            add(filterField, BorderLayout.CENTER)
            add(refreshButton, BorderLayout.EAST)
        }

        val actionButtons = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
            add(ignoreProcessButton)
            add(ignoreTitleButton)
            add(closeButton)
        }

        val bottomBar = JPanel(BorderLayout(8, 6)).apply {
            add(statusLabel, BorderLayout.NORTH)
            add(actionButtons, BorderLayout.SOUTH)
        }

        return JPanel(BorderLayout(0, 10)).apply {
            border = BorderFactory.createEmptyBorder(12, 14, 12, 14)
            add(topBar, BorderLayout.NORTH)
            add(JScrollPane(windowList), BorderLayout.CENTER)
            add(bottomBar, BorderLayout.SOUTH)
        }
    }

    private fun wireHandlers() {
        filterField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = applyFilter()
            override fun removeUpdate(e: DocumentEvent?) = applyFilter()
            override fun changedUpdate(e: DocumentEvent?) = applyFilter()
        })
        refreshButton.addActionListener { reloadOpenWindows() }
        windowList.addListSelectionListener { updateActionButtons() }
        ignoreProcessButton.addActionListener { addSelectedProcess() }
        ignoreTitleButton.addActionListener { addSelectedExactTitle() }
        closeButton.addActionListener { dialog.dispose() }
        dialog.rootPane.registerKeyboardAction(
            { dialog.dispose() },
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW,
        )
    }

    private fun updateActionButtons() {
        val selected = windowList.selectedValue
        ignoreProcessButton.isEnabled = selected != null && selected.processName.isNotBlank()
        ignoreTitleButton.isEnabled = selected != null && selected.title.isNotBlank()
    }
}
