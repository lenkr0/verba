package io.github.lenkr0.verba.overlay

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import io.github.lenkr0.verba.BuildConfig
import io.github.lenkr0.verba.capture.extraDefinition
import io.github.lenkr0.verba.capture.text
import io.github.lenkr0.verba.data.Capture
import io.github.lenkr0.verba.data.VocabRepository
import io.github.lenkr0.verba.dictionary.DictionaryLookup
import io.github.lenkr0.verba.language.Lemmatizer
import io.github.lenkr0.verba.language.ScriptDetector
import io.github.lenkr0.verba.language.Sentence
import io.github.lenkr0.verba.language.Token
import io.github.lenkr0.verba.language.WordTokenizer
import io.github.lenkr0.verba.ocr.Bounds
import io.github.lenkr0.verba.ocr.JoinedText
import io.github.lenkr0.verba.ocr.Layout
import io.github.lenkr0.verba.ocr.OcrEngine
import io.github.lenkr0.verba.ocr.Point
import io.github.lenkr0.verba.ocr.Quad
import io.github.lenkr0.verba.ocr.TextBlock
import io.github.lenkr0.verba.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.max

enum class OverlayMessage { NothingFound, Failed }

/** What the dictionary says about the chosen word. */
enum class LookupStatus { Looking, Found, NotFound, NoDictionary }

/** The chosen word, shown in the card. */
data class ChosenWord(
    /** The whole speech bubble or paragraph, and the word in it. */
    val text: String,
    val range: IntRange,
    val language: String,
    val targetLanguage: String,
    val status: LookupStatus,
    val lemma: String,
    val reading: String? = null,
    /** The first senses, best first. */
    val senses: List<String> = emptyList(),
    /** Entries come from a dictionary into English because there is none into the reader's language. */
    val fallback: Boolean = false,
    /** Already in the word list. */
    val known: Boolean = false,
    val saved: Boolean = false,
    /** Where the word stands on the screen: one area per line. */
    val highlights: List<Bounds> = emptyList(),
) {
    val word get() = text.substring(range)
}

data class OverlayState(
    /** Text found on the screen; null while searching. */
    val areas: List<Bounds>? = null,
    val reading: Boolean = false,
    val word: ChosenWord? = null,
    val message: OverlayMessage? = null,
)

/**
 * One use of the overlay: a frozen picture of the screen, the text on it and
 * the word being looked up. Only finding the text takes long, so it starts at
 * once; the lines are read in the background, the tapped ones first.
 */
class LookupSession(
    val image: Bitmap,
    private val engine: OcrEngine,
    private val dictionary: DictionaryLookup,
    private val vocabulary: VocabRepository,
    private val settings: SettingsRepository,
    private val sourceApp: String?,
    private val sourceAppLabel: String?,
    parent: CoroutineScope,
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val state = MutableStateFlow(OverlayState())
    val uiState: StateFlow<OverlayState> = state.asStateFlow()

    private class Group(val bounds: Bounds, val thickness: Float, val block: Deferred<TextBlock?>)

    private val groups: Deferred<List<Group>> = scope.async { findText() }
    private var job: Job? = null
    private var capture: Capture? = null

    /** Whether Japanese kana was seen on this screen: kanji alone then means Japanese, not Chinese. */
    private var japanese = false

    init {
        // Read everything in the background, so the next tap finds its text ready
        scope.launch { runCatching { groups.await().forEach { it.block.join() } } }
    }

    private suspend fun findText(): List<Group> = try {
        val start = SystemClock.elapsedRealtime()
        val quads = engine.detect(image, MAX_SIDE)
        log("found ${quads.size} lines", start)
        val found = Layout.groups(quads).map { group(it.map(quads::get)) }
        state.update { it.copy(areas = found.map(Group::bounds), message = if (found.isEmpty()) OverlayMessage.NothingFound else null) }
        found
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "text recognition failed", e)
        state.update { it.copy(areas = emptyList(), message = OverlayMessage.Failed) }
        emptyList()
    }

    private fun group(quads: List<Quad>) = Group(
        bounds = quads.map(Bounds::of).reduce(Bounds::union),
        thickness = quads.map { if (it.isVertical) it.width else it.height }.average().toFloat(),
        block = scope.async(start = CoroutineStart.LAZY) {
            val lines = try {
                quads.mapNotNull { engine.read(image, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "reading failed", e)
                emptyList()
            }
            if (lines.isEmpty()) null else TextBlock(lines).also { if (it.text.any(::isKana)) japanese = true }
        },
    )

    /** Looks up the word at [point]; [onMiss] when there is no text there. */
    fun tap(point: Point, onMiss: () -> Unit) = select(onMiss) { groups ->
        groups.filter { it.distanceTo(point) <= it.thickness }
            .sortedBy { it.distanceTo(point) }
            .firstNotNullOfOrNull { group -> word(group) { text, tokens -> WordPicker.wordAt(text, tokens, point) } }
    }

    /** Looks up the words inside a circled or swiped [area]. */
    fun circle(area: Bounds, onMiss: () -> Unit) = select(onMiss) { groups ->
        groups.filter { it.bounds.overlaps(area) }
            .mapNotNull { group -> word(group) { text, tokens -> WordPicker.wordsIn(text, tokens, area) } }
            .maxByOrNull { it.range.last - it.range.first }
    }

    /** Looks up another word of the text shown in the card. */
    fun chooseInText(index: Int) {
        val current = selection ?: return
        val range = WordPicker.wordContaining(current.tokens, index) ?: return
        job?.cancel()
        job = scope.launch { lookUp(current.copy(range = range)) }
    }

    /** Reads the text as [language]; the guess follows from now on. */
    fun chooseLanguage(language: String) {
        val current = selection ?: return
        settings.noteLanguageUsed(language)
        val next = current.copy(language = language, sentences = WordTokenizer.sentences(current.shown, language))
        val range = WordPicker.wordContaining(next.tokens, current.range.first) ?: return
        job?.cancel()
        job = scope.launch { lookUp(next.copy(range = range)) }
    }

    /** Languages the text may be in: used before, or with a dictionary. */
    val languages: List<String>
        get() = (settings.settings.value.recentLanguages + dictionary.installed().map { it.sourceLanguage }).distinct()

    fun closeWord() {
        job?.cancel()
        selection = null
        state.update { it.copy(word = null, reading = false) }
    }

    fun close() = scope.cancel()

    private data class Selection(val text: JoinedText, val shown: String, val language: String, val sentences: List<Sentence>, val range: IntRange) {
        /** Words with offsets into the whole text. */
        val tokens: List<Token> get() = sentences.flatMap { s -> s.tokens.map { it.copy(start = it.start + s.start, end = it.end + s.start) } }
    }

    private var selection: Selection? = null

    private fun select(onMiss: () -> Unit, find: suspend (List<Group>) -> Selection?) {
        job?.cancel()
        job = scope.launch {
            state.update { it.copy(reading = true) }
            val start = SystemClock.elapsedRealtime()
            val found = find(groups.await())
            log("read the tapped text", start)
            state.update { it.copy(reading = false) }
            if (found == null) onMiss() else lookUp(found)
        }
    }

    private suspend fun word(group: Group, pick: (JoinedText, List<Token>) -> IntRange?): Selection? {
        val joined = group.block.await()?.joined ?: return null
        val shown = WordPicker.sentenceCase(joined.text)
        val language = languageOf(shown)
        val selection = Selection(joined, shown, language, WordTokenizer.sentences(shown, language), IntRange.EMPTY)
        return pick(joined, selection.tokens)?.let { selection.copy(range = it) }
    }

    private fun languageOf(text: String): String {
        val guess = ScriptDetector.guess(text, settings.settings.value.recentLanguages)
        return if (guess == "zh" && japanese) "ja" else guess
    }

    private suspend fun lookUp(selected: Selection) {
        selection = selected
        val target = settings.settings.value.targetLanguage
        val word = selected.shown.substring(selected.range)
        val sentence = selected.sentences.firstOrNull { selected.range.first in it.start..<it.start + it.text.length }
        val lemma = Lemmatizer.forLanguage(selected.language).lemma(word)
        show(ChosenWord(selected.shown, selected.range, selected.language, target, LookupStatus.Looking, lemma), selected)

        val start = SystemClock.elapsedRealtime()
        // A circled phrase is looked up as a whole, a tapped word together with what follows ("gave up")
        val circled = selected.tokens.count { it.isWord && it.start in selected.range } > 1
        val following = if (circled || sentence == null) word else selected.shown.substring(selected.range.first, sentence.start + sentence.text.length)
        val result = dictionary.lookup(selected.language, target, word, following)
        log("looked up \"$word\"", start)
        if (result == null) {
            val status = if (dictionary.canLookUp(selected.language, target)) LookupStatus.NotFound else LookupStatus.NoDictionary
            prepare(selected, selected.range, sentence, lemma, "", "")
            show(ChosenWord(selected.shown, selected.range, selected.language, target, status, lemma), selected)
            return
        }
        // The match can be longer or shorter than the tapped piece (食べ|た, "gave up")
        val matched = result.matched
        val range = if (selected.shown.startsWith(matched, selected.range.first)) {
            selected.range.first..<selected.range.first + matched.length
        } else {
            selected.range
        }
        val best = result.entries.first()
        val sense = best.senses.firstOrNull { it.translations.isNotEmpty() } ?: best.senses.first()
        prepare(selected, range, sentence, best.lemma, sense.text(), sense.extraDefinition())
        val existing = vocabulary.existing(selected.language, best.lemma)
        show(
            ChosenWord(
                text = selected.shown,
                range = range,
                language = selected.language,
                targetLanguage = target,
                status = LookupStatus.Found,
                lemma = best.lemma,
                reading = best.reading?.takeIf { it != best.lemma },
                senses = best.senses.map { it.text() }.filter { it.isNotBlank() }.distinct().take(MAX_SENSES),
                fallback = result.fallback,
                known = existing != null,
            ),
            selected,
        )
    }

    private fun show(word: ChosenWord, selected: Selection) =
        state.update { it.copy(word = word.copy(highlights = WordPicker.highlights(selected.text, word.range)), message = null) }

    private fun prepare(selected: Selection, range: IntRange, sentence: Sentence?, lemma: String, translation: String, definition: String) {
        val start = sentence?.let { range.first - it.start } ?: -1
        val end = if (sentence != null && start >= 0) start + (range.last - range.first + 1) else -1
        val whole = sentence != null && end <= sentence.text.length
        capture = Capture(
            language = selected.language,
            targetLanguage = settings.settings.value.targetLanguage,
            wordForm = selected.shown.substring(range),
            lemma = lemma,
            translation = translation,
            definition = definition,
            sentence = if (whole) sentence.text else selected.shown,
            wordStart = if (whole) start else range.first,
            wordEnd = if (whole) end else range.last + 1,
            sourceTitle = null,
            sourceApp = sourceApp,
            sourceAppLabel = sourceAppLabel,
        )
    }

    /** Saves the word with its sentence and the book last used with this app. */
    fun save() {
        val ready = capture ?: return
        val shown = state.value.word ?: return
        if (shown.saved) return
        state.update { it.copy(word = shown.copy(saved = true)) }
        scope.launch {
            vocabulary.save(ready.copy(sourceTitle = vocabulary.lastTitleForApp(sourceApp)))
            settings.noteLanguageUsed(ready.language)
        }
    }

    private fun Group.distanceTo(p: Point): Float {
        val dx = max(0f, max(bounds.left - p.x, p.x - bounds.right))
        val dy = max(0f, max(bounds.top - p.y, p.y - bounds.bottom))
        return Point(0f, 0f).distanceTo(Point(dx, dy))
    }

    private fun Bounds.overlaps(o: Bounds) = left < o.right && right > o.left && top < o.bottom && bottom > o.top

    private fun isKana(c: Char) = Character.UnicodeScript.of(c.code).let { it == Character.UnicodeScript.HIRAGANA || it == Character.UnicodeScript.KATAKANA }

    private fun log(what: String, since: Long) {
        if (BuildConfig.BUILD_TYPE != "release") Log.d(TAG, "$what in ${SystemClock.elapsedRealtime() - since} ms")
    }

    companion object {
        const val TAG = "VerbaLookup"
        private const val MAX_SENSES = 3

        /** Text on a phone screen is large: less detail than for photos is enough, and faster. */
        private const val MAX_SIDE = 1440
    }
}
