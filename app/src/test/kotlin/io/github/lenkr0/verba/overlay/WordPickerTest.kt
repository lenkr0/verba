package io.github.lenkr0.verba.overlay

import io.github.lenkr0.verba.language.Token
import io.github.lenkr0.verba.ocr.Bounds
import io.github.lenkr0.verba.ocr.Layout
import io.github.lenkr0.verba.ocr.Point
import io.github.lenkr0.verba.ocr.Quad
import io.github.lenkr0.verba.ocr.TextBlock
import io.github.lenkr0.verba.ocr.TextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WordPickerTest {
    /** A horizontal line with 10 px wide, 20 px high characters. */
    private fun line(text: String, left: Float, top: Float) = TextLine(
        text,
        Quad(Point(left, top), Point(left + 10 * text.length, top), Point(left + 10 * text.length, top + 20), Point(left, top + 20)),
        0.9f,
        text.indices.map { Point(left + 10 * it + 5, top + 10) },
    )

    /** Words are letters, everything else is punctuation – enough for these tests (ICU needs a device). */
    private fun tokens(text: String) = Regex("\\p{L}+|\\P{L}+").findAll(text).map {
        Token(it.value, it.range.first, it.range.last + 1, it.value.first().isLetter())
    }.toList()

    private val block = TextBlock(listOf(line("Don", 0f, 0f), line("never linger", 0f, 25f), line("there.", 0f, 50f)))
    private val text = block.joined
    private fun word(range: IntRange?) = range?.let { text.text.substring(it) }

    @Test
    fun joinedTextKeepsThePlaceOfEveryCharacter() {
        assertEquals("Don never linger there.", text.text)
        assertEquals(text.text.length, text.places.size)
        assertNull(text.places[3]) // the space added between two lines
        assertEquals(Point(5f, 35f), text.places[4]?.center) // "n" of never
        assertEquals(2, text.places.last()?.line)
    }

    @Test
    fun aHyphenAtTheLineEndDisappearsWithItsPlace() {
        val joined = Layout.joinLines(listOf(line("LIN-", 0f, 0f), line("GER ON", 0f, 25f)))
        assertEquals("LINGER ON", joined.text)
        assertEquals(joined.text.length, joined.places.size)
        assertEquals(1, joined.places[3]?.line)
    }

    @Test
    fun tapFindsTheWordUnderTheFinger() {
        val tokens = tokens(text.text)
        assertEquals("linger", word(WordPicker.wordAt(text, tokens, Point(85f, 33f))))
        assertEquals("there", word(WordPicker.wordAt(text, tokens, Point(52f, 62f)))) // on the full stop
        assertEquals("Don", word(WordPicker.wordAt(text, tokens, Point(15f, 8f))))
        assertNull(WordPicker.wordAt(text, tokens, Point(400f, 300f)))
    }

    @Test
    fun circlingSelectsWholeWords() {
        val tokens = tokens(text.text)
        assertEquals("never linger", word(WordPicker.wordsIn(text, tokens, Bounds(30f, 22f, 95f, 48f))))
        assertEquals("never linger there", word(WordPicker.wordsIn(text, tokens, Bounds(0f, 22f, 200f, 72f))))
        assertNull(WordPicker.wordsIn(text, tokens, Bounds(300f, 0f, 400f, 20f)))
    }

    @Test
    fun highlightsAreOnePerLine() {
        val boxes = WordPicker.highlights(text, 10..<text.text.length)
        assertEquals(2, boxes.size)
        // From the "l" (center 65) to the "r" (center 115), half a character more on each side
        assertEquals(Bounds(60f, 25f, 120f, 45f), boxes[0])
    }

    @Test
    fun comicCapitalsBecomeReadable() {
        assertEquals("Don't linger. I said no!", WordPicker.sentenceCase("DON'T LINGER. I SAID NO!"))
        assertEquals("She lives in NYC.", WordPicker.sentenceCase("She lives in NYC."))
        assertEquals("今日はいい天気ですね", WordPicker.sentenceCase("今日はいい天気ですね"))
        assertEquals("OK", WordPicker.sentenceCase("OK"))
    }
}
