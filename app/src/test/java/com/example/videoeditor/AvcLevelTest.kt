package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvcLevelTest {
    @Test
    fun commonSizesGetTheLowestLevelThatFits() {
        assertEquals(0x200, AvcLevel.needed(1280, 720, 30, 8_000_000))
        assertEquals(0x800, AvcLevel.needed(1920, 1080, 30, 18_700_000))
        // 1080p30 above 25 Mbit/s needs level 4.1, 1080p60 needs 4.2
        assertEquals(0x1000, AvcLevel.needed(1920, 1080, 30, 30_000_000))
        assertEquals(0x2000, AvcLevel.needed(1080, 1920, 60, 37_000_000))
    }

    @Test
    fun whatNoLevelCarriesGivesNull() {
        assertNull(AvcLevel.needed(7680, 4320, 60, 40_000_000))
    }
}
