package com.openless.dock

import com.openless.dock.model.DockStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DockStringsTest {

    @Test
    fun zhAndEnCatalogsHaveCompleteKeyParity() {
        assertEquals(DockStrings.allEnKeys(), DockStrings.allZhKeys())
        assertTrue(DockStrings.allEnKeys().size >= 40)
    }

    @Test
    fun languagePreferenceOverridesSystemLocale() {
        assertTrue(DockStrings.isChinese("zh-CN", Locale.US))
        assertFalse(DockStrings.isChinese("en", Locale.SIMPLIFIED_CHINESE))
        assertTrue(DockStrings.isChinese("auto", Locale.SIMPLIFIED_CHINESE))
        assertFalse(DockStrings.isChinese("auto", Locale.US))
    }

    @Test
    fun liveTranslationLookupResolvesBothLanguages() {
        assertEquals("长按说话", DockStrings.t("seg.voiceHold", "zh-CN", Locale.US))
        assertEquals("Hold to Talk", DockStrings.t("seg.voiceHold", "en", Locale.CHINA))
        assertEquals("仅输入框", DockStrings.t("seg.autoFocus", "zh-CN", Locale.US))
        assertEquals("Text Input", DockStrings.t("seg.autoFocus", "en", Locale.CHINA))
    }
}
