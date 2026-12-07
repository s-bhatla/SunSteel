package com.sunsteel.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test
    fun comparesVersionsNumerically() {
        assertTrue(Updates.isNewer("1.10", "1.9"))
        assertTrue(Updates.isNewer("v1.5", "1.4"))
        assertTrue(Updates.isNewer("2.0", "1.4.3"))
        assertFalse(Updates.isNewer("1.4", "1.4"))
        assertFalse(Updates.isNewer("1.4.0", "1.4"))
        assertFalse(Updates.isNewer("1.3", "1.4"))
    }

    @Test
    fun releaseNotesKeepOnlyWhatsNewAsPlainText() {
        val body = "**Install:** download `SunSteel-1.5.apk` on your phone.\n\n### What's new\n- **Graphs** have a grid.\n- Sort offers *Your order*."
        assertEquals("• Graphs have a grid.\n• Sort offers Your order.", Updates.plainNotes(body))
        assertEquals("Fixes.", Updates.plainNotes("Fixes."))
    }
}
