package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartCoreTest {
    /** The recogniser's worst case: every word a line and a paragraph of its own. */
    private fun word(text: String, l: Int, t: Int, r: Int, b: Int, i: Int) = OcrWord(text, Box(l, t, r, b), 90f, i, i)

    private fun read(words: List<OcrWord>): String {
        val out = SmartLayout.arrange(words)
        return OcrResult(1000, 1000, out).textOf(out.indices.toList())
    }

    @Test
    fun persianLineIsReadFromTheRight() {
        val words = listOf(word("ما", 100, 100, 160, 140, 0), word("و", 175, 110, 190, 135, 1), word("سلام", 205, 95, 320, 142, 2))
        assertEquals("سلام و ما", read(words))
    }

    @Test
    fun englishInsidePersianStaysInItsOwnOrder() {
        val words = listOf(
            word("است", 100, 100, 160, 140, 0), word("New", 175, 100, 250, 140, 1),
            word("York", 265, 100, 350, 140, 2), word("شهر", 365, 100, 440, 140, 3)
        )
        assertEquals("شهر New York است", read(words))
    }

    @Test
    fun scatteredWordsBecomeLinesAndAParagraph() {
        val words = listOf(
            word("world", 210, 100, 320, 140, 0), word("Hello", 100, 100, 195, 140, 1),
            word("again", 100, 160, 200, 200, 2), word("Far", 800, 800, 880, 840, 3)
        )
        val out = SmartLayout.arrange(words)
        val result = OcrResult(1000, 1000, out)
        assertEquals("Hello world", result.textOf(result.lineOf(0)))
        assertEquals("Hello world\nagain", result.textOf(result.paragraphOf(0)))
        assertEquals("Far", out.last().text)
    }

    @Test
    fun separateColumnsAreNotOneLineAndLoneMarksAreDropped() {
        val words = listOf(word("left", 50, 100, 150, 140, 0), word("right", 600, 100, 720, 140, 1), word("-", 900, 500, 920, 505, 2))
        val out = SmartLayout.arrange(words)
        assertEquals(listOf("left", "right"), out.map { it.text })
        assertTrue(out[0].line != out[1].line)
    }

    @Test
    fun aMarkedRegionStaysOnItsOwn() {
        val words = listOf(word("one", 100, 100, 180, 140, 0), OcrWord("two", Box(190, 100, 270, 140), 100f, 1, 1, true))
        val out = SmartLayout.arrange(words)
        assertTrue(out[0].line != out[1].line)
    }

    @Test
    fun aRewrittenWordDoesNotRunIntoItsNeighbours() {
        val result = OcrResult(1000, 400, SmartLayout.arrange(listOf(
            word("aaaa", 100, 100, 200, 140, 0), word("bbbb", 215, 100, 315, 140, 1), word("cccc", 330, 100, 430, 140, 2)
        )))
        val middle = SmartPlace.fit(result, listOf(1), 1)
        assertTrue(middle.maxWidth <= 118f)
        val first = SmartPlace.fit(result, listOf(0), 1)
        assertEquals(2, first.align)
        val last = SmartPlace.fit(result, listOf(2), 1)
        assertEquals(0, last.align)
        assertEquals(160f, last.maxWidth, 0.5f)
    }

    @Test
    fun aWholeLineKeepsItsAlignmentAndStaysInThePicture() {
        val result = OcrResult(500, 400, listOf(word("title", 380, 100, 480, 140, 0)))
        val fit = SmartPlace.fit(result, listOf(0), 2)
        assertEquals(2, fit.align)
        assertEquals(160f, fit.maxWidth, 0.5f)
    }

    @Test
    fun theSizeFollowsTheOldLetters() {
        assertEquals(0.5f, SmartPlace.scale(30f, 60f, 100f, 200f), 0.001f)
        // A wider font is made a little smaller, but never far from the height
        assertTrue(SmartPlace.scale(30f, 60f, 100f, 800f) > 0.4f)
    }
}
