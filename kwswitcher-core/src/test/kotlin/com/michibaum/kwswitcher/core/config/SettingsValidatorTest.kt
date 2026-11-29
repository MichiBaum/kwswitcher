package com.michibaum.kwswitcher.core.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsValidatorTest {

    @Test
    fun `canonicalizeHotkey normalizes aliases and formatHotkeyPreview renders readable shortcuts`() {
        val aliased = HotkeyConfig(modifier = " control ", triggerKey = " ` ", reverseModifier = " alt ")
        val canonical = SettingsValidator.canonicalizeHotkey(aliased)
        assertEquals(HotkeyConfig(modifier = "CTRL", triggerKey = "BACKTICK", reverseModifier = "ALT"), canonical)
        assertEquals(
            "Forward: Ctrl + ` (Backtick)   ·   Reverse: Ctrl + Alt + ` (Backtick)",
            SettingsValidator.formatHotkeyPreview(canonical),
        )

        val winLetter = HotkeyConfig(modifier = "windows", triggerKey = "k", reverseModifier = "shift")
        assertEquals(
            HotkeyConfig(modifier = "WIN", triggerKey = "K", reverseModifier = "SHIFT"),
            SettingsValidator.canonicalizeHotkey(winLetter),
        )
        assertEquals(
            "Forward: Win + K   ·   Reverse: Win + Shift + K",
            SettingsValidator.formatHotkeyPreview(winLetter),
        )
    }

    @Test
    fun `validate rejects colliding modifiers and malformed regex patterns while deduplicating entries`() {
        val collidingAlt = SwitcherConfig(
            hotkey = HotkeyConfig(modifier = "ALT", triggerKey = "TAB", reverseModifier = "ALT"),
        )
        val altValidation = SettingsValidator.validate(collidingAlt)
        assertFalse(altValidation.isValid)
        assertTrue(altValidation.errors.single().contains("ALT"))

        val collidingCtrl = SwitcherConfig(
            hotkey = HotkeyConfig(modifier = "CTRL", triggerKey = "SPACE", reverseModifier = "CTRL"),
        )
        assertFalse(SettingsValidator.validate(collidingCtrl).isValid)

        val brokenRegexDraft = SwitcherConfig(
            ignoredProcesses = listOf(" Spotify.exe ", "spotify", "  ", "SearchHost.exe"),
            ignoredTitlePatterns = listOf(" ^Valid$ ", "^Valid$", "[unclosed"),
        )
        val regexValidation = SettingsValidator.validate(brokenRegexDraft)
        assertFalse(regexValidation.isValid)
        assertTrue(regexValidation.errors.single().contains("[unclosed"))
        assertEquals(listOf("Spotify.exe", "SearchHost.exe"), regexValidation.normalizedConfig.ignoredProcesses)
        assertEquals(listOf("^Valid$", "[unclosed"), regexValidation.normalizedConfig.ignoredTitlePatterns)

        assertNull(SettingsValidator.validateRegexPattern("^Picture-in-Picture$"))
        assertNotNull(SettingsValidator.validateRegexPattern("   "))
        assertNotNull(SettingsValidator.validateRegexPattern("(unclosed"))

        assertFalse(SettingsValidator.validate(SwitcherConfig(maxOverlayHeightPercent = 19)).isValid)
        assertFalse(SettingsValidator.validate(SwitcherConfig(maxOverlayHeightPercent = 96)).isValid)
        assertTrue(SettingsValidator.validate(SwitcherConfig(maxOverlayHeightPercent = 20)).isValid)
        assertTrue(SettingsValidator.validate(SwitcherConfig(maxOverlayHeightPercent = 75)).isValid)
        assertTrue(SettingsValidator.validate(SwitcherConfig(maxOverlayHeightPercent = 95)).isValid)
    }

    @Test
    fun `formatProcessIgnoreEntry and escapeExactTitleRegex produce clean matching rules`() {
        assertEquals("", SettingsValidator.formatProcessIgnoreEntry("   "))
        assertEquals("", SettingsValidator.formatProcessIgnoreEntry(".exe"))
        assertEquals("firefox.exe", SettingsValidator.formatProcessIgnoreEntry("firefox"))
        assertEquals("TextInputHost.exe", SettingsValidator.formatProcessIgnoreEntry(" TextInputHost.EXE "))

        val trickyTitle = "Build [Admin] (v1.2) - $100.*?"
        val escapedPattern = SettingsValidator.escapeExactTitleRegex(trickyTitle)
        assertFalse(escapedPattern.contains("\\Q"))
        assertEquals("^Build \\[Admin\\] \\(v1\\.2\\) - \\$100\\.\\*\\?$", escapedPattern)

        val config = SwitcherConfig(ignoredTitlePatterns = listOf(escapedPattern))
        assertTrue(config.validationWarnings.isEmpty())
        assertTrue(config.isIgnored(processName = "cmd", title = trickyTitle))
        assertFalse(config.isIgnored(processName = "cmd", title = "Prefix $trickyTitle"))
        assertFalse(config.isIgnored(processName = "cmd", title = "$trickyTitle Suffix"))
    }
}
