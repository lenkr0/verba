package io.github.lenkr0.verba.overlay

import io.github.lenkr0.verba.language.Token
import io.github.lenkr0.verba.ocr.Bounds
import io.github.lenkr0.verba.ocr.JoinedText
import io.github.lenkr0.verba.ocr.Point

/** Finds the word the finger means in a recognized block of text. */
object WordPicker {
    /** A tap further away from any character than this many character sizes hits nothing. */
    private const val REACH = 1.5f

    /** At least half the width of a character, in line heights. */
    private const val HALF = 0.25f

    /** UTF-16 range of the word at [tap], or null when no word is near. */
    fun wordAt(text: JoinedText, tokens: List<Token>, tap: Point): IntRange? {
        val index = nearest(text, tap) ?: return null
        return wordContaining(tokens, index)
    }

    /**
     * The words inside a circled or swiped [area] (grown to whole words), or
     * null when it contains none. Characters count when their center is inside.
     */
    fun wordsIn(text: JoinedText, tokens: List<Token>, area: Bounds): IntRange? {
        val inside = text.places.indices.filter { i -> text.places[i]?.let { area.contains(it.center.x, it.center.y) } == true }
        val words = tokens.filter { token -> token.isWord && inside.any { it in token.start..<token.end } }
        if (words.isEmpty()) return null
        return words.minOf { it.start }..<words.maxOf { it.end }
    }

    /** The word with character [index]; on punctuation or a space, the closest word in reading order. */
    fun wordContaining(tokens: List<Token>, index: Int): IntRange? {
        val words = tokens.filter { it.isWord }
        val word = words.firstOrNull { index in it.start..<it.end }
            ?: words.minByOrNull { if (index < it.start) it.start - index else index - it.end + 1 }
        return word?.let { it.start..<it.end }
    }

    private fun nearest(text: JoinedText, tap: Point): Int? {
        var best: Int? = null
        var bestDistance = Float.MAX_VALUE
        text.places.forEachIndexed { i, place ->
            if (place == null) return@forEachIndexed
            val distance = place.center.distanceTo(tap)
            if (distance < bestDistance && distance <= REACH * place.size) {
                best = i
                bestDistance = distance
            }
        }
        return best
    }

    /** Areas to highlight for the characters in [range]: one per line the range runs over. */
    fun highlights(text: JoinedText, range: IntRange): List<Bounds> =
        range.filter { text.places.getOrNull(it) != null }
            .groupBy { text.places[it]!!.line }
            .values
            .map { highlight(text, it.first(), it.last()) }

    /** The area of the characters from [first] to [last], which are in one line. */
    private fun highlight(text: JoinedText, first: Int, last: Int): Bounds {
        val a = text.places[first]!!
        val b = text.places[last]!!
        // Ends halfway to the neighbors, so it doesn't reach into the words next to it
        val before = halfway(text, first, first - 1) ?: halfway(text, first, first + 1) ?: 0f
        val after = halfway(text, last, last + 1) ?: halfway(text, last, last - 1) ?: 0f
        val half = maxOf(a.size, b.size) / 2
        return if (a.vertical) {
            Bounds(minOf(a.center.x, b.center.x) - half, a.center.y - maxOf(before, a.size * HALF), maxOf(a.center.x, b.center.x) + half, b.center.y + maxOf(after, b.size * HALF))
        } else {
            Bounds(a.center.x - maxOf(before, a.size * HALF), minOf(a.center.y, b.center.y) - half, b.center.x + maxOf(after, b.size * HALF), maxOf(a.center.y, b.center.y) + half)
        }
    }

    /** Half the distance between two characters of the same line. */
    private fun halfway(text: JoinedText, index: Int, neighbor: Int): Float? {
        val a = text.places[index] ?: return null
        val b = text.places.getOrNull(neighbor)?.takeIf { it.line == a.line } ?: return null
        return a.center.distanceTo(b.center) / 2
    }

    /**
     * Comics are lettered in capitals: "DON'T LINGER." reads better – and is
     * saved better – as "Don't linger." The length never changes, so places
     * stay valid. Text that isn't all capitals is returned as it is.
     */
    fun sentenceCase(text: String): String {
        val letters = text.filter { it.isLetter() && it.isUpperCase() != it.isLowerCase() }
        if (letters.length < MIN_CAPS || letters.count { it.isUpperCase() } < letters.length * CAPS_SHARE) return text
        val lower = text.lowercase()
        if (lower.length != text.length) return text
        val out = StringBuilder(lower)
        var capital = true
        for (i in out.indices) {
            val c = out[i]
            if (c.isLetter()) {
                val alone = (i == 0 || !out[i - 1].isLetter()) && (i == out.lastIndex || !out[i + 1].isLetter())
                if (capital || (c == 'i' && alone)) out[i] = c.uppercaseChar()
                capital = false
            } else if (c == '.' || c == '!' || c == '?' || c == '…') {
                capital = true
            }
        }
        return out.toString()
    }

    private const val MIN_CAPS = 3
    private const val CAPS_SHARE = 0.9
}
