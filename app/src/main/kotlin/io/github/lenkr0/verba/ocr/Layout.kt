package io.github.lenkr0.verba.ocr

import kotlin.math.max
import kotlin.math.min

/**
 * One recognized line (or column of vertical text). [centers] holds, per
 * UTF-16 character, where it stands on the page; empty if unknown.
 */
data class TextLine(
    val text: String,
    val quad: Quad,
    val confidence: Float,
    val centers: List<Point> = emptyList(),
) {
    val vertical get() = quad.isVertical
    val bounds get() = Bounds.of(quad)

    /** Height of a horizontal line, width of a column: about the size of a character. */
    val thickness get() = if (vertical) quad.width else quad.height
}

/** Lines that belong together – a speech bubble, a paragraph – in reading order. */
data class TextBlock(val lines: List<TextLine>) {
    val vertical get() = lines.first().vertical
    val bounds get() = lines.map { it.bounds }.reduce(Bounds::union)
    val joined: JoinedText by lazy { Layout.joinLines(lines) }
    val text get() = joined.text
}

/** Where one character of a joined text comes from; null for spaces added between lines. */
data class CharPlace(val line: Int, val center: Point, val size: Float, val vertical: Boolean = false)

/** A block's lines as one text, with the place of every character on the page. */
class JoinedText(val text: String, val places: List<CharPlace?>)

/**
 * Groups lines into blocks: lines of the same orientation and similar size
 * that are next to each other. Vertical columns read right to left (Japanese
 * and traditional Chinese manga), horizontal lines top to bottom.
 */
internal object Layout {
    /** Lines further apart than this many line heights don't belong together. */
    private const val MAX_GAP = 1.0f
    private const val MAX_SIZE_RATIO = 1.8f

    fun blocks(lines: List<TextLine>): List<TextBlock> =
        groups(lines.map { it.quad }).map { group -> TextBlock(group.map(lines::get)) }

    /** Indices of the quads that belong together, each group in reading order, top to bottom on the page. */
    fun groups(quads: List<Quad>): List<List<Int>> {
        val parent = IntArray(quads.size) { it }
        fun find(i: Int): Int {
            var r = i
            while (parent[r] != r) r = parent[r]
            parent[i] = r
            return r
        }
        for (i in quads.indices) {
            for (j in i + 1..<quads.size) {
                if (belongTogether(quads[i], quads[j])) parent[find(i)] = find(j)
            }
        }
        return quads.indices.groupBy(::find).values
            .map { ordered(it, quads) }
            .sortedWith(compareBy({ g -> g.minOf { quads[it].top } }, { g -> g.minOf { quads[it].left } }))
    }

    private fun ordered(group: List<Int>, quads: List<Quad>): List<Int> =
        if (quads[group.first()].isVertical) {
            group.sortedWith(compareBy({ -quads[it].right }, { quads[it].top }))
        } else {
            group.sortedWith(compareBy({ quads[it].top }, { quads[it].left }))
        }

    private fun belongTogether(a: Quad, b: Quad): Boolean {
        if (a.isVertical != b.isVertical) return false
        val ab = Bounds.of(a)
        val bb = Bounds.of(b)
        return if (a.isVertical) {
            // Columns side by side: their size is their width
            val size = min(ab.width, bb.width)
            sizeRatio(ab.width, bb.width) && overlap(ab.top, ab.bottom, bb.top, bb.bottom) &&
                gap(ab.left, ab.right, bb.left, bb.right) <= MAX_GAP * size
        } else {
            val size = min(ab.height, bb.height)
            sizeRatio(ab.height, bb.height) && overlap(ab.left, ab.right, bb.left, bb.right) &&
                gap(ab.top, ab.bottom, bb.top, bb.bottom) <= MAX_GAP * size
        }
    }

    private fun sizeRatio(a: Float, b: Float) = max(a, b) <= MAX_SIZE_RATIO * min(a, b)

    private fun overlap(a0: Float, a1: Float, b0: Float, b1: Float) = min(a1, b1) > max(a0, b0)

    private fun gap(a0: Float, a1: Float, b0: Float, b1: Float) = max(0f, max(a0, b0) - min(a1, b1))

    fun join(lines: List<String>): String = join(lines.map { it to null }).text

    fun joinLines(lines: List<TextLine>): JoinedText = join(
        lines.mapIndexed { index, line ->
            val places = line.centers.takeIf { it.size == line.text.length }
                ?.map { CharPlace(index, it, line.thickness, line.vertical) }
            line.text to places
        },
    )

    /**
     * Joins lines into one text: with a space between words of space-separated
     * scripts, without for Chinese and Japanese; a word broken with a hyphen
     * at the end of a line is joined again.
     */
    private fun join(lines: List<Pair<String, List<CharPlace>?>>): JoinedText {
        val out = StringBuilder()
        val places = ArrayList<CharPlace?>()
        for ((raw, rawPlaces) in lines) {
            val start = raw.indexOfFirst { !it.isWhitespace() }
            if (start < 0) continue
            val end = raw.indexOfLast { !it.isWhitespace() } + 1
            val line = raw.substring(start, end)
            if (out.isNotEmpty()) {
                val last = out.last()
                val next = line.first()
                if (last == '-' && out.length >= 2 && out[out.length - 2].isLetter() && next.isLetter() && sameCase(out[out.length - 2], next)) {
                    out.setLength(out.length - 1)
                    places.removeAt(places.lastIndex)
                } else if (spaced(last) && spaced(next)) {
                    out.append(' ')
                    places += null
                }
            }
            out.append(line)
            for (i in start..<end) places += rawPlaces?.get(i)
        }
        return JoinedText(out.toString(), places)
    }

    /** "con-/tinue" and the all-caps "CON-/TINUE" of comics, but not "Anglo-/Saxon". */
    private fun sameCase(a: Char, b: Char) = a.isLowerCase() == b.isLowerCase()

    /** Characters of scripts that separate words with spaces (Latin, Cyrillic, Greek, digits, punctuation). */
    private fun spaced(c: Char): Boolean {
        val block = Character.UnicodeScript.of(c.code)
        return block == Character.UnicodeScript.LATIN || block == Character.UnicodeScript.CYRILLIC ||
            block == Character.UnicodeScript.GREEK || block == Character.UnicodeScript.HANGUL ||
            (block == Character.UnicodeScript.COMMON && c.code < 0x3000)
    }
}
