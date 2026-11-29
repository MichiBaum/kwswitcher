package com.michibaum.kwswitcher.core.ui.settings

import com.michibaum.kwswitcher.core.config.HotkeyConfig
import com.michibaum.kwswitcher.core.config.SettingsValidator
import com.michibaum.kwswitcher.core.config.SwitcherConfig
import com.michibaum.kwswitcher.core.config.ThemeOption
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.DefaultListCellRenderer
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel

/**
 * Form panel for editing global shortcut dropdowns, UI theme, overlay height limit, and row badge visibility.
 */
class GeneralSettingsPanel(private val onChanged: () -> Unit = {}) : JPanel(BorderLayout()) {

    private var suppressEvents: Boolean = false

    internal val modifierCombo = JComboBox(SettingsValidator.SUPPORTED_MODIFIERS.toTypedArray())
    internal val triggerKeyCombo = JComboBox(SettingsValidator.SUPPORTED_TRIGGER_KEYS.toTypedArray())
    internal val reverseModifierCombo = JComboBox(SettingsValidator.SUPPORTED_REVERSE_MODIFIERS.toTypedArray())
    internal val hotkeyPreviewLabel = JLabel()

    internal val themeCombo = JComboBox(ThemeOption.entries.toTypedArray()).apply {
        renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?,
                value: Any?,
                index: Int,
                isSelected: Boolean,
                cellHasFocus: Boolean,
            ): Component {
                val display = (value as? ThemeOption)
                    ?.name
                    ?.lowercase()
                    ?.replaceFirstChar(Char::uppercase)
                    ?: value
                return super.getListCellRendererComponent(list, display, index, isSelected, cellHasFocus)
            }
        }
    }

    internal val maxHeightPercentSpinner = JSpinner(
        SpinnerNumberModel(
            SwitcherConfig.DEFAULT_MAX_OVERLAY_HEIGHT_PERCENT,
            SwitcherConfig.MIN_OVERLAY_HEIGHT_PERCENT,
            SwitcherConfig.MAX_OVERLAY_HEIGHT_PERCENT,
            5,
        ),
    )

    internal val showMonitorBadgeCheckbox = JCheckBox("Show monitor badge ([Mon 1], [Mon 2]) on multi-monitor setups")
    internal val showMinimizedBadgeCheckbox = JCheckBox("Show minimized badge ([Minimized]) on minimized windows")

    init {
        border = BorderFactory.createEmptyBorder(14, 16, 14, 16)
        val content = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(buildHotkeySection())
            add(Box.createVerticalStrut(14))
            add(buildAppearanceSection())
            add(Box.createVerticalGlue())
        }
        add(content, BorderLayout.NORTH)
        wireListeners()
        updateHotkeyPreview()
    }

    fun loadFrom(config: SwitcherConfig) {
        suppressEvents = true
        try {
            val canonicalHotkey = SettingsValidator.canonicalizeHotkey(config.hotkey)
            modifierCombo.selectedItem = canonicalHotkey.modifier
            triggerKeyCombo.selectedItem = canonicalHotkey.triggerKey
            reverseModifierCombo.selectedItem = canonicalHotkey.reverseModifier
            themeCombo.selectedItem = config.theme
            maxHeightPercentSpinner.value = config.effectiveMaxOverlayHeightPercent
            showMonitorBadgeCheckbox.isSelected = config.showMonitorBadge
            showMinimizedBadgeCheckbox.isSelected = config.showMinimizedBadge
            updateHotkeyPreview()
        } finally {
            suppressEvents = false
        }
    }

    fun currentHotkey(): HotkeyConfig = HotkeyConfig(
        modifier = (modifierCombo.selectedItem as? String) ?: "ALT",
        triggerKey = (triggerKeyCombo.selectedItem as? String) ?: "TAB",
        reverseModifier = (reverseModifierCombo.selectedItem as? String) ?: "SHIFT",
    )

    fun applyTo(base: SwitcherConfig): SwitcherConfig = base.copy(
        hotkey = currentHotkey(),
        theme = (themeCombo.selectedItem as? ThemeOption) ?: ThemeOption.SYSTEM,
        maxOverlayHeightPercent = (maxHeightPercentSpinner.value as? Number)?.toInt()
            ?: SwitcherConfig.DEFAULT_MAX_OVERLAY_HEIGHT_PERCENT,
        showMonitorBadge = showMonitorBadgeCheckbox.isSelected,
        showMinimizedBadge = showMinimizedBadgeCheckbox.isSelected,
    )

    private fun buildHotkeySection(): JPanel {
        val section = createTitledSection("Global Hotkey")
        val grid = JPanel(GridBagLayout())
        val gbc = GridBagConstraints().apply {
            insets = Insets(5, 6, 5, 6)
            anchor = GridBagConstraints.WEST
            fill = GridBagConstraints.HORIZONTAL
        }

        addLabeledRow(grid, gbc, row = 0, labelText = "Primary Modifier:", control = modifierCombo)
        addLabeledRow(grid, gbc, row = 1, labelText = "Trigger Key:", control = triggerKeyCombo)
        addLabeledRow(grid, gbc, row = 2, labelText = "Reverse Modifier:", control = reverseModifierCombo)

        gbc.gridx = 0
        gbc.gridy = 3
        gbc.gridwidth = 2
        gbc.weightx = 1.0
        gbc.insets = Insets(10, 6, 4, 6)
        hotkeyPreviewLabel.font = hotkeyPreviewLabel.font.deriveFont(Font.BOLD)
        grid.add(hotkeyPreviewLabel, gbc)

        section.add(grid, BorderLayout.CENTER)
        return section
    }

    private fun buildAppearanceSection(): JPanel {
        val section = createTitledSection("Appearance & Badges")
        val grid = JPanel(GridBagLayout())
        val gbc = GridBagConstraints().apply {
            insets = Insets(5, 6, 5, 6)
            anchor = GridBagConstraints.WEST
            fill = GridBagConstraints.HORIZONTAL
        }

        addLabeledRow(grid, gbc, row = 0, labelText = "Theme:", control = themeCombo)
        addLabeledRow(grid, gbc, row = 1, labelText = "Max Overlay Height (%):", control = maxHeightPercentSpinner)

        gbc.gridx = 0
        gbc.gridy = 2
        gbc.gridwidth = 2
        gbc.weightx = 1.0
        grid.add(showMonitorBadgeCheckbox, gbc)

        gbc.gridy = 3
        grid.add(showMinimizedBadgeCheckbox, gbc)

        section.add(grid, BorderLayout.CENTER)
        return section
    }

    private fun addLabeledRow(panel: JPanel, gbc: GridBagConstraints, row: Int, labelText: String, control: Component) {
        gbc.gridx = 0
        gbc.gridy = row
        gbc.gridwidth = 1
        gbc.weightx = 0.0
        panel.add(JLabel(labelText), gbc)

        gbc.gridx = 1
        gbc.weightx = 1.0
        panel.add(control, gbc)
    }

    private fun createTitledSection(title: String): JPanel = JPanel(BorderLayout()).apply {
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createTitledBorder(title),
            BorderFactory.createEmptyBorder(6, 8, 8, 8),
        )
        alignmentX = LEFT_ALIGNMENT
    }

    private fun wireListeners() {
        val hotkeyListener = {
            updateHotkeyPreview()
            notifyChanged()
        }
        modifierCombo.addActionListener { hotkeyListener() }
        triggerKeyCombo.addActionListener { hotkeyListener() }
        reverseModifierCombo.addActionListener { hotkeyListener() }
        themeCombo.addActionListener { notifyChanged() }
        maxHeightPercentSpinner.addChangeListener { notifyChanged() }
        showMonitorBadgeCheckbox.addActionListener { notifyChanged() }
        showMinimizedBadgeCheckbox.addActionListener { notifyChanged() }
    }

    private fun updateHotkeyPreview() {
        hotkeyPreviewLabel.text = SettingsValidator.formatHotkeyPreview(currentHotkey())
    }

    private fun notifyChanged() {
        if (!suppressEvents) {
            onChanged()
        }
    }
}
