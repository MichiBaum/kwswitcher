package com.michibaum.kwswitcher.core.ui

import com.formdev.flatlaf.FlatClientProperties
import com.michibaum.kwswitcher.core.config.SwitcherConfig
import com.michibaum.kwswitcher.core.config.ThemeManager
import com.michibaum.kwswitcher.core.config.ThemePalette
import com.michibaum.kwswitcher.core.coordinator.SwitcherCoordinator
import com.michibaum.kwswitcher.core.coordinator.SwitcherIntent
import com.michibaum.kwswitcher.core.coordinator.SwitcherUiState
import com.michibaum.kwswitcher.core.domain.OverlayConstants
import com.michibaum.kwswitcher.core.domain.WindowMatch
import com.michibaum.kwswitcher.core.input.KeyCommandMapper
import com.michibaum.kwswitcher.core.port.WindowIconPort
import com.michibaum.kwswitcher.core.sandbox.SyntheticWindowIconPort
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Font
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.AbstractListModel
import javax.swing.BorderFactory
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Undecorated, always-on-top Swing + FlatLaf overlay dialog for searching, cycling,
 * and managing open windows (`FR-2`, `FR-6`, `FR-8`, `DX-2`, `DX-3`).
 * Depends strictly on `core` ports, [KeyCommandMapper], and [SwitcherCoordinator].
 */
class SwitcherOverlay(
    private val coordinator: SwitcherCoordinator,
    private val iconPort: WindowIconPort = SyntheticWindowIconPort(),
    private val activeMonitorBoundsProvider: () -> Rectangle? = { null },
    private val onRequestForegroundFocus: () -> Unit = {},
    initialConfig: SwitcherConfig = SwitcherConfig(),
    initialPalette: ThemePalette = ThemeManager.DARK_PALETTE,
    internal val workAreaNormalizer: (Rectangle?) -> Rectangle? = OverlayBoundsCalculator::resolveLogicalWorkArea,
) {
    internal val listModel = WindowMatchListModel()
    private var currentConfig: SwitcherConfig = initialConfig
    private var anchoredTopY: Int? = null
    private var lastRawWorkArea: Rectangle? = null
    private var suppressDocumentEvents = false
    internal var showingEmptyState: Boolean = false
        private set

    private val renderer = WindowListCellRenderer(iconPort = iconPort).apply {
        config = initialConfig
        palette = initialPalette
    }

    internal val searchField = JTextField().apply {
        font = Font("Segoe UI", Font.PLAIN, 16)
        putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Type to filter open windows...")
        putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true)
        focusTraversalKeysEnabled = false
    }

    internal val windowList = object : JList<WindowMatch>(listModel) {
        override fun getScrollableTracksViewportWidth(): Boolean = true
    }.apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = renderer
        fixedCellHeight = OverlayBoundsCalculator.DEFAULT_ROW_HEIGHT
        isFocusable = false
        focusTraversalKeysEnabled = false
    }

    internal val emptyStateLabel = JLabel(EMPTY_STATE_TEXT, SwingConstants.CENTER).apply {
        font = Font("Segoe UI", Font.PLAIN, 14)
        isOpaque = true
    }

    private val rootPanel = JPanel(BorderLayout(0, 0))

    internal val scrollPane = JScrollPane(windowList).apply {
        border = BorderFactory.createEmptyBorder()
        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER
    }

    private val centerLayout = CardLayout()
    private val centerPanel = JPanel(centerLayout).apply {
        isOpaque = true
        add(scrollPane, CARD_LIST)
        add(emptyStateLabel, CARD_EMPTY)
    }

    internal val dialog = JDialog().apply {
        title = OverlayConstants.OVERLAY_WINDOW_TITLE
        isUndecorated = true
        isAlwaysOnTop = true
        defaultCloseOperation = JDialog.HIDE_ON_CLOSE
        focusTraversalKeysEnabled = false

        rootPanel.add(searchField, BorderLayout.NORTH)
        rootPanel.add(centerPanel, BorderLayout.CENTER)

        contentPane = rootPanel
    }

    val isDialogVisible: Boolean
        get() = dialog.isVisible

    init {
        applyPalette(initialPalette)
        dialog.setSize(
            OverlayBoundsCalculator.DEFAULT_OVERLAY_WIDTH,
            computeChromeHeight() + OverlayBoundsCalculator.DEFAULT_ROW_HEIGHT,
        )
        dialog.setLocationRelativeTo(null)
        configureInputHandlers()
    }

    /**
     * Updates the active configuration and theme palette on the Swing Event Dispatch Thread.
     */
    fun updateConfigAndTheme(config: SwitcherConfig, palette: ThemePalette) {
        val applyBlock = {
            currentConfig = config
            renderer.config = config
            renderer.palette = palette
            applyPalette(palette)
            SwingUtilities.updateComponentTreeUI(dialog)
            applyPalette(palette)
            if (dialog.isVisible) {
                applyOverlayLayout(
                    rawWorkArea = lastRawWorkArea ?: activeMonitorBoundsProvider(),
                    itemCount = listModel.size,
                    openingFromHidden = false,
                )
            }
            windowList.repaint()
        }
        if (SwingUtilities.isEventDispatchThread()) {
            applyBlock()
        } else {
            SwingUtilities.invokeLater(applyBlock)
        }
    }

    private fun applyPalette(palette: ThemePalette) {
        rootPanel.background = palette.dialogBackground
        rootPanel.border = BorderFactory.createLineBorder(palette.dialogBorder, 1)
        searchField.background = palette.dialogBackground
        searchField.foreground = palette.titleForeground
        searchField.border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, palette.searchBorder),
            BorderFactory.createEmptyBorder(10, 12, 10, 12),
        )
        scrollPane.border = BorderFactory.createEmptyBorder()
        windowList.background = palette.listBackground
        scrollPane.viewport.background = palette.listBackground
        centerPanel.background = palette.listBackground
        emptyStateLabel.background = palette.listBackground
        emptyStateLabel.foreground = palette.badgeForeground
    }

    /**
     * Ensures Swing keyboard input focus is placed on the search field while the overlay remains visible.
     */
    fun ensureSearchFocus() {
        val focusBlock = {
            if (dialog.isVisible && !searchField.hasFocus()) {
                searchField.requestFocusInWindow()
            }
        }
        if (SwingUtilities.isEventDispatchThread()) {
            focusBlock()
        } else {
            SwingUtilities.invokeLater(focusBlock)
        }
    }

    /**
     * Renders the latest [state] snapshot on the Swing Event Dispatch Thread.
     */
    fun render(state: SwitcherUiState) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater { renderOnEdt(state) }
        } else {
            renderOnEdt(state)
        }
    }

    private fun renderOnEdt(state: SwitcherUiState) {
        if (!state.isVisible) {
            anchoredTopY = null
            lastRawWorkArea = null
            if (dialog.isVisible) {
                dialog.isVisible = false
            }
            return
        }

        val openingFromHidden = !dialog.isVisible
        if (openingFromHidden) {
            anchoredTopY = null
        }

        if (searchField.text != state.query) {
            suppressDocumentEvents = true
            try {
                searchField.text = state.query
                searchField.caretPosition = state.query.length
            } finally {
                suppressDocumentEvents = false
            }
        }

        val badgeStateChanged = renderer.armedKillHwnd != state.armedKillHwnd ||
            renderer.multiMonitorDetected != state.multiMonitorDetected
        renderer.armedKillHwnd = state.armedKillHwnd
        renderer.multiMonitorDetected = state.multiMonitorDetected

        listModel.setItems(state.matches)
        showingEmptyState = state.matches.isEmpty()
        centerLayout.show(centerPanel, if (showingEmptyState) CARD_EMPTY else CARD_LIST)

        val rawWorkArea = state.activeMonitorWorkArea ?: activeMonitorBoundsProvider()
        lastRawWorkArea = rawWorkArea
        applyOverlayLayout(
            rawWorkArea = rawWorkArea,
            itemCount = state.matches.size,
            openingFromHidden = openingFromHidden,
        )
        syncListSelection(state.matches, state.selectedIndex)

        if (badgeStateChanged) {
            windowList.repaint()
        }

        if (openingFromHidden) {
            dialog.isVisible = true
            dialog.toFront()
        }
        if (!searchField.hasFocus()) {
            searchField.requestFocusInWindow()
        }
        if (openingFromHidden) {
            onRequestForegroundFocus()
        }
    }

    private fun applyOverlayLayout(rawWorkArea: Rectangle?, itemCount: Int, openingFromHidden: Boolean) {
        val logicalWorkArea = workAreaNormalizer(rawWorkArea)
        val rowHeight = windowList.fixedCellHeight.takeIf { it > 0 } ?: OverlayBoundsCalculator.DEFAULT_ROW_HEIGHT
        val spec = OverlayBoundsCalculator.compute(
            OverlayLayoutInputs(
                overlayWidth = OverlayBoundsCalculator.DEFAULT_OVERLAY_WIDTH,
                chromeHeight = computeChromeHeight(),
                rowHeight = rowHeight,
                itemCount = itemCount,
                maxHeightPercent = currentConfig.effectiveMaxOverlayHeightPercent,
                workArea = logicalWorkArea,
                previousAnchoredTopY = if (openingFromHidden) null else anchoredTopY,
            ),
        )
        anchoredTopY = spec.anchoredTopY
        val targetScrollPolicy = if (spec.verticalScrollNeeded) {
            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
        } else {
            ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER
        }
        if (scrollPane.verticalScrollBarPolicy != targetScrollPolicy) {
            scrollPane.verticalScrollBarPolicy = targetScrollPolicy
        }
        if (logicalWorkArea != null) {
            if (dialog.bounds != spec.bounds) {
                dialog.bounds = spec.bounds
            }
        } else {
            if (dialog.width != spec.bounds.width || dialog.height != spec.bounds.height) {
                dialog.setSize(spec.bounds.width, spec.bounds.height)
            }
            if (openingFromHidden) {
                dialog.setLocationRelativeTo(null)
                anchoredTopY = dialog.y
            }
        }
        dialog.validate()
    }

    private fun computeChromeHeight(): Int {
        val dialogInsets = dialog.insets
        val rootInsets = rootPanel.insets
        val contentInsets = if (showingEmptyState) emptyStateLabel.insets else scrollPane.insets
        return dialogInsets.top + dialogInsets.bottom +
            rootInsets.top + rootInsets.bottom +
            searchField.preferredSize.height +
            contentInsets.top + contentInsets.bottom
    }

    private fun syncListSelection(matches: List<WindowMatch>, selectedIndex: Int) {
        if (matches.isNotEmpty() && selectedIndex in matches.indices) {
            if (windowList.selectedIndex != selectedIndex) {
                windowList.selectedIndex = selectedIndex
            }
            windowList.ensureIndexIsVisible(selectedIndex)
        } else {
            windowList.clearSelection()
        }
    }

    private fun configureInputHandlers() {
        searchField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onTextChanged()
            override fun removeUpdate(e: DocumentEvent?) = onTextChanged()
            override fun changedUpdate(e: DocumentEvent?) = onTextChanged()

            private fun onTextChanged() {
                if (!suppressDocumentEvents) {
                    coordinator.dispatch(SwitcherIntent.SetQuery(searchField.text))
                }
            }
        })

        searchField.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, emptySet())
        searchField.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, emptySet())

        searchField.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                handleOverlayKeyEvent(e)
            }
        })

        windowList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                handleListMouseClicked(e)
            }
        })

        dialog.addWindowFocusListener(object : WindowAdapter() {
            override fun windowLostFocus(e: WindowEvent?) {
                handleWindowLostFocus()
            }
        })
    }

    internal fun handleListMouseClicked(e: MouseEvent) {
        if (e.clickCount < 1) return
        if (!SwingUtilities.isLeftMouseButton(e) && e.button != MouseEvent.NOBUTTON) return
        val idx = windowList.locationToIndex(e.point)
        if (idx >= 0 && windowList.getCellBounds(idx, idx)?.contains(e.point) == true) {
            coordinator.dispatch(SwitcherIntent.ConfirmAtIndex(idx))
        }
    }

    internal fun handleOverlayKeyEvent(e: KeyEvent) {
        val intent = KeyCommandMapper.mapSwingKeyEvent(
            event = e,
            isQueryEmpty = searchField.text.isEmpty(),
        ) ?: return

        e.consume()
        coordinator.dispatch(intent)
    }

    internal fun handleWindowLostFocus() {
        coordinator.dispatch(SwitcherIntent.Dismiss(fromFocusLoss = true))
    }

    fun dispose() {
        if (SwingUtilities.isEventDispatchThread()) {
            dialog.dispose()
        } else {
            SwingUtilities.invokeLater {
                dialog.dispose()
            }
        }
    }

    /**
     * Bulk-updating [AbstractListModel] backed directly by an immutable [List] of [WindowMatch].
     */
    internal class WindowMatchListModel : AbstractListModel<WindowMatch>() {
        private var items: List<WindowMatch> = emptyList()

        override fun getSize(): Int = items.size

        override fun getElementAt(index: Int): WindowMatch = items[index]

        fun setItems(newItems: List<WindowMatch>) {
            if (items === newItems || items == newItems) {
                return
            }
            val oldSize = items.size
            val newSize = newItems.size
            items = newItems
            val minSize = minOf(oldSize, newSize)
            if (minSize > 0) {
                fireContentsChanged(this, 0, minSize - 1)
            }
            if (newSize > oldSize) {
                fireIntervalAdded(this, oldSize, newSize - 1)
            } else if (oldSize > newSize) {
                fireIntervalRemoved(this, newSize, oldSize - 1)
            }
        }
    }

    companion object {
        internal const val EMPTY_STATE_TEXT: String = "No matching windows"
        private const val CARD_LIST: String = "LIST"
        private const val CARD_EMPTY: String = "EMPTY"
    }
}
