package io.github.lenkr0.verba.ocr

/**
 * Turns the recognizer's output into text (greedy CTC decoding): per time
 * step the most likely class; repeats collapse, class 0 is "nothing here".
 * Classes 1..n are the dictionary's characters, n+1 is a space.
 */
internal class CtcDecoder(private val dictionary: List<String>) {
    /** [steps]: per UTF-16 character of [text], the time step (place along the line) it was read at. */
    data class Result(val text: String, val confidence: Float, val steps: List<Int> = emptyList())

    /** [output] = [class, probability, class, probability, ...] */
    fun decode(output: FloatArray): Result {
        val text = StringBuilder()
        val steps = ArrayList<Int>()
        var sum = 0f
        var count = 0
        var last = BLANK
        for (t in 0..<output.size / 2) {
            val cls = output[2 * t].toInt()
            if (cls != BLANK && cls != last) {
                val char = if (cls - 1 < dictionary.size) dictionary[cls - 1] else " "
                text.append(char)
                repeat(char.length) { steps += t }
                sum += output[2 * t + 1]
                count++
            }
            last = cls
        }
        // Trimmed together, so steps stay aligned with the characters
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) return Result("", if (count == 0) 0f else sum / count)
        val end = text.indexOfLast { !it.isWhitespace() } + 1
        return Result(text.substring(start, end), sum / count, steps.subList(start, end).toList())
    }

    private companion object {
        const val BLANK = 0
    }
}
