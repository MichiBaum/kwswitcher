package com.michibaum.kwswitcher.core.config

import java.util.regex.PatternSyntaxException

/**
 * Validation result produced when checking an in-memory [SwitcherConfig] draft in the Settings UI.
 */
data class SettingsValidationResult(val normalizedConfig: SwitcherConfig, val errors: List<String>) {
    val isValid: Boolean
        get() = errors.isEmpty()
}

/**
 * Pure validation, canonicalization, and pattern-building helpers for the Settings UI.
 */
object SettingsValidator {

    val SUPPORTED_MODIFIERS: List<String> = listOf("ALT", "CTRL", "WIN")
    val SUPPORTED_REVERSE_MODIFIERS: List<String> = listOf("SHIFT", "CTRL", "ALT")
    val SUPPORTED_TRIGGER_KEYS: List<String> = listOf("TAB", "SPACE", "BACKTICK") +
        ('A'..'Z').map { it.toString() }

    private const val REGEX_METACHARACTERS: String = "\\^$.|?*+()[]{}"

    /**
     * Converts any [HotkeyConfig] into canonical uppercase option tokens matching the UI dropdowns.
     */
    fun canonicalizeHotkey(hotkey: HotkeyConfig): HotkeyConfig {
        val canonicalModifier = when (hotkey.resolvedModifier) {
            HotkeyModifier.ALT -> "ALT"
            HotkeyModifier.CTRL -> "CTRL"
            HotkeyModifier.WIN -> "WIN"
        }
        val canonicalReverse = when (hotkey.resolvedReverseModifier) {
            HotkeyReverseModifier.SHIFT -> "SHIFT"
            HotkeyReverseModifier.CTRL -> "CTRL"
            HotkeyReverseModifier.ALT -> "ALT"
        }
        val canonicalTrigger = when (val trigger = hotkey.resolvedTrigger) {
            HotkeyTrigger.Tab -> "TAB"
            HotkeyTrigger.Space -> "SPACE"
            HotkeyTrigger.Backtick -> "BACKTICK"
            is HotkeyTrigger.Letter -> trigger.upperChar.toString()
        }
        return HotkeyConfig(
            modifier = canonicalModifier,
            triggerKey = canonicalTrigger,
            reverseModifier = canonicalReverse,
        )
    }

    /**
     * Formats a human-readable summary of forward and reverse global shortcuts.
     */
    fun formatHotkeyPreview(hotkey: HotkeyConfig): String {
        val modLabel = when (hotkey.resolvedModifier) {
            HotkeyModifier.ALT -> "Alt"
            HotkeyModifier.CTRL -> "Ctrl"
            HotkeyModifier.WIN -> "Win"
        }
        val revLabel = when (hotkey.resolvedReverseModifier) {
            HotkeyReverseModifier.SHIFT -> "Shift"
            HotkeyReverseModifier.CTRL -> "Ctrl"
            HotkeyReverseModifier.ALT -> "Alt"
        }
        val triggerLabel = when (val trigger = hotkey.resolvedTrigger) {
            HotkeyTrigger.Tab -> "Tab"
            HotkeyTrigger.Space -> "Space"
            HotkeyTrigger.Backtick -> "` (Backtick)"
            is HotkeyTrigger.Letter -> trigger.upperChar.toString()
        }
        return "Forward: $modLabel + $triggerLabel   ·   Reverse: $modLabel + $revLabel + $triggerLabel"
    }

    /**
     * Normalizes a process name into `<name>.exe` format suitable for `ignoredProcesses`,
     * or returns an empty string if blank.
     */
    fun formatProcessIgnoreEntry(rawProcess: String): String {
        val trimmed = rawProcess.trim()
        val stem = trimmed.removeSuffix(".exe").removeSuffix(".EXE").trim()
        if (stem.isEmpty()) {
            return ""
        }
        return if (trimmed.endsWith(".exe", ignoreCase = true)) {
            "$stem.exe"
        } else {
            "$stem.exe"
        }
    }

    /**
     * Builds a readable anchored regex (`^...$`) matching [title] exactly without `\Q...\E` noise.
     */
    fun escapeExactTitleRegex(title: String): String {
        val trimmed = title.trim()
        val sb = StringBuilder(trimmed.length + 4)
        sb.append('^')
        for (ch in trimmed) {
            if (ch in REGEX_METACHARACTERS) {
                sb.append('\\')
            }
            sb.append(ch)
        }
        sb.append('$')
        return sb.toString()
    }

    /**
     * Validates a single regex pattern string, returning an error message or `null` if valid.
     */
    fun validateRegexPattern(pattern: String): String? {
        val trimmed = pattern.trim()
        if (trimmed.isEmpty()) {
            return "Title regex pattern cannot be blank."
        }
        return try {
            Regex(trimmed, RegexOption.IGNORE_CASE)
            null
        } catch (e: PatternSyntaxException) {
            "Invalid regex '$trimmed': ${e.description}"
        }
    }

    /**
     * Normalizes and validates [draft], returning structured errors if any hotkey or regex rules are invalid.
     */
    fun validate(draft: SwitcherConfig): SettingsValidationResult {
        val errors = mutableListOf<String>()
        val canonicalHotkey = canonicalizeHotkey(draft.hotkey)

        if (hasModifierConflict(canonicalHotkey)) {
            errors.add(
                "Primary modifier and reverse modifier cannot both be ${canonicalHotkey.modifier}.",
            )
        }

        if (draft.maxOverlayHeightPercent !in
            SwitcherConfig.MIN_OVERLAY_HEIGHT_PERCENT..SwitcherConfig.MAX_OVERLAY_HEIGHT_PERCENT
        ) {
            errors.add(
                "Max overlay height must be between ${SwitcherConfig.MIN_OVERLAY_HEIGHT_PERCENT}% " +
                    "and ${SwitcherConfig.MAX_OVERLAY_HEIGHT_PERCENT}%.",
            )
        }

        val normalizedProcesses = deduplicateProcesses(draft.ignoredProcesses)
        val normalizedPatterns = draft.ignoredTitlePatterns
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        for (pattern in normalizedPatterns) {
            validateRegexPattern(pattern)?.let { errors.add(it) }
        }

        val normalizedConfig = draft.copy(
            hotkey = canonicalHotkey,
            ignoredProcesses = normalizedProcesses,
            ignoredTitlePatterns = normalizedPatterns,
        )
        return SettingsValidationResult(
            normalizedConfig = normalizedConfig,
            errors = errors,
        )
    }

    private fun hasModifierConflict(hotkey: HotkeyConfig): Boolean = when (hotkey.resolvedModifier) {
        HotkeyModifier.ALT -> hotkey.resolvedReverseModifier == HotkeyReverseModifier.ALT
        HotkeyModifier.CTRL -> hotkey.resolvedReverseModifier == HotkeyReverseModifier.CTRL
        HotkeyModifier.WIN -> false
    }

    private fun deduplicateProcesses(processes: List<String>): List<String> {
        val seenStems = HashSet<String>()
        val result = mutableListOf<String>()
        for (entry in processes) {
            val trimmed = entry.trim()
            val stem = trimmed.removeSuffix(".exe").removeSuffix(".EXE").trim().lowercase()
            if (stem.isNotEmpty() && seenStems.add(stem)) {
                result.add(trimmed)
            }
        }
        return result
    }
}
