package io.github.lenkr0.verba.overlay

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.lenkr0.verba.R
import io.github.lenkr0.verba.language.Languages
import io.github.lenkr0.verba.ocr.Bounds
import io.github.lenkr0.verba.ocr.OcrModelError
import io.github.lenkr0.verba.ocr.OcrModels
import io.github.lenkr0.verba.ocr.Point
import io.github.lenkr0.verba.ui.theme.LocalEInkMode
import kotlin.math.roundToInt

private const val DIM = 0.38f
private val Highlight = Color(0xFFFFC857)

/**
 * The frozen screen: text stands out, everything else is dimmed. Tap a word
 * or draw a circle around several. [origin] is this window's place on the
 * screen, [scale] the size of the read image compared with the screen.
 */
@Composable
internal fun LookupScreen(
    session: LookupSession?,
    models: OcrModels,
    picture: ImageBitmap,
    origin: Offset,
    scale: Float,
    onMore: (ChosenWord) -> Unit,
    onGetDictionaries: () -> Unit,
    onClose: () -> Unit,
) {
    val eInk = LocalEInkMode.current
    val state = session?.uiState?.collectAsState()?.value ?: OverlayState()
    var size by remember { mutableStateOf(IntSize.Zero) }
    val stroke = remember { mutableStateListOf<Offset>() }

    fun toImage(o: Offset) = Point((o.x + origin.x) * scale, (o.y + origin.y) * scale)

    // Nothing there: the first tap closes the card, the next one the overlay
    fun miss() {
        if (session?.uiState?.value?.word != null) session.closeWord() else onClose()
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(session) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    stroke.clear()
                    stroke += down.position
                    var drawn = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        if (change.changedToUp()) {
                            if (session != null) {
                                if (drawn) session.circle(area(stroke, 24.dp.toPx(), ::toImage), ::miss) else session.tap(toImage(down.position), ::miss)
                            }
                            change.consume()
                            break
                        }
                        stroke += change.position
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) drawn = true
                    }
                    stroke.clear()
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val shown = (1f / scale)
            drawImage(
                picture,
                dstOffset = IntOffset(-origin.x.roundToInt(), -origin.y.roundToInt()),
                dstSize = IntSize((picture.width * shown).roundToInt(), (picture.height * shown).roundToInt()),
            )
        }
        Marks(state, eInk, origin, scale)
        StrokeLine(stroke, eInk)

        val cardOnTop = state.word?.highlights?.takeIf { it.isNotEmpty() }?.reduce(Bounds::union)
            ?.let { ((it.top + it.bottom) / 2 / scale - origin.y) > size.height * 0.55f } ?: false
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
            when {
                session == null -> Panel(Alignment.BottomCenter, eInk) { ModelsCard(models, onClose) }
                state.word != null -> Panel(if (cardOnTop) Alignment.TopCenter else Alignment.BottomCenter, eInk) {
                    WordCard(
                        word = state.word,
                        languages = session.languages,
                        onChoose = session::chooseInText,
                        onLanguage = session::chooseLanguage,
                        onSave = session::save,
                        onMore = { onMore(state.word) },
                        onGetDictionaries = onGetDictionaries,
                        onClose = onClose,
                    )
                }
                else -> Hint(state, eInk, onClose)
            }
        }
    }
}

/**
 * Everything the overlay shows, with made-up content. Composing it once
 * invisibly lets Android load and compile the code, which makes the first
 * real lookup as quick as the following ones.
 */
@Composable
internal fun LookupWarmUp() {
    val word = ChosenWord(
        text = "A word.", range = 2..5, language = "en", targetLanguage = "en", status = LookupStatus.Found, lemma = "word",
        reading = "word", senses = listOf("word", "word"), highlights = listOf(Bounds(0f, 0f, 40f, 20f)),
    )
    Box(Modifier.fillMaxSize()) {
        Marks(OverlayState(areas = word.highlights, word = word), eInk = false, Offset.Zero, 1f)
        StrokeLine(listOf(Offset.Zero, Offset(9f, 9f)), eInk = false)
        Panel(Alignment.BottomCenter, eInk = false) { WordCard(word, listOf("en"), {}, {}, {}, {}, {}, {}) }
        Hint(OverlayState(), eInk = false) {}
    }
}

/** The area someone circled; a line drawn through words gets some height. */
private fun area(stroke: List<Offset>, minSize: Float, toImage: (Offset) -> Point): Bounds {
    var left = stroke.minOf { it.x }
    var right = stroke.maxOf { it.x }
    var top = stroke.minOf { it.y }
    var bottom = stroke.maxOf { it.y }
    if (right - left < minSize) {
        val center = (left + right) / 2
        left = center - minSize / 2
        right = center + minSize / 2
    }
    if (bottom - top < minSize) {
        val center = (top + bottom) / 2
        top = center - minSize / 2
        bottom = center + minSize / 2
    }
    val a = toImage(Offset(left, top))
    val b = toImage(Offset(right, bottom))
    return Bounds(a.x, a.y, b.x, b.y)
}

@Composable
private fun Marks(state: OverlayState, eInk: Boolean, origin: Offset, scale: Float) {
    val dim = remember { Animatable(0f) }
    LaunchedEffect(Unit) { if (!eInk) dim.animateTo(DIM, tween(180)) }

    fun DrawScope.box(area: Bounds, padding: Float, draw: DrawScope.(Offset, Size) -> Unit) = draw(
        Offset(area.left / scale - origin.x - padding, area.top / scale - origin.y - padding),
        Size(area.width / scale + 2 * padding, area.height / scale + 2 * padding),
    )

    // Offscreen, so that the text areas can be cut out of the dimming
    Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
        val round = CornerRadius(6.dp.toPx())
        if (!eInk) {
            drawRect(Color.Black, alpha = dim.value)
            state.areas.orEmpty().forEach { area ->
                box(area, 5.dp.toPx()) { at, size -> drawRoundRect(Color.Black, at, size, round, blendMode = BlendMode.Clear) }
            }
        } else {
            state.areas.orEmpty().forEach { area ->
                box(area, 4.dp.toPx()) { at, size -> drawRoundRect(Color.Black, at, size, round, Stroke(1.5.dp.toPx())) }
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val round = CornerRadius(4.dp.toPx())
        state.word?.highlights.orEmpty().forEach { area ->
            box(area, 2.dp.toPx()) { at, size ->
                if (eInk) {
                    drawRoundRect(Color.Black, at, size, round, Stroke(3.dp.toPx()))
                } else {
                    drawRoundRect(Highlight, at, size, round, alpha = 0.45f)
                    drawRoundRect(Highlight, at, size, round, Stroke(2.dp.toPx()))
                }
            }
        }
    }
}

@Composable
private fun StrokeLine(stroke: List<Offset>, eInk: Boolean) {
    val color = if (eInk) Color.Black else Highlight
    Canvas(Modifier.fillMaxSize()) {
        if (stroke.size < 2) return@Canvas
        val path = Path().apply {
            moveTo(stroke[0].x, stroke[0].y)
            for (i in 1..<stroke.size) lineTo(stroke[i].x, stroke[i].y)
        }
        drawPath(path, color, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun BoxScope.Panel(alignment: Alignment, eInk: Boolean, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(eInk) }
    LaunchedEffect(Unit) { shown = true }
    val fromTop = alignment == Alignment.TopCenter
    AnimatedVisibility(
        visible = shown,
        modifier = Modifier.align(alignment),
        enter = if (eInk) EnterTransition.None else fadeIn(tween(120)) + slideInVertically(tween(180)) { if (fromTop) -it / 4 else it / 4 },
        exit = ExitTransition.None,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = if (eInk) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow,
            border = if (eInk) BorderStroke(2.dp, MaterialTheme.colorScheme.outline) else null,
            shadowElevation = if (eInk) 0.dp else 12.dp,
            content = content,
        )
    }
}

/** A small pill: what to do, or that there is nothing to do. */
@Composable
private fun BoxScope.Hint(state: OverlayState, eInk: Boolean, onClose: () -> Unit) {
    Surface(
        modifier = Modifier.align(Alignment.BottomCenter),
        shape = RoundedCornerShape(50),
        color = if (eInk) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.inverseSurface,
        contentColor = if (eInk) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.inverseOnSurface,
        border = if (eInk) BorderStroke(2.dp, MaterialTheme.colorScheme.outline) else null,
    ) {
        Row(Modifier.padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!eInk && state.message == null && (state.areas == null || state.reading)) {
                CircularProgressIndicator(Modifier.padding(end = 12.dp).size(18.dp), color = MaterialTheme.colorScheme.inversePrimary, strokeWidth = 2.dp)
            }
            Text(
                stringResource(
                    when {
                        state.message == OverlayMessage.NothingFound -> R.string.overlay_nothing_found
                        state.message == OverlayMessage.Failed -> R.string.overlay_failed
                        state.areas == null -> R.string.overlay_searching
                        else -> R.string.overlay_hint
                    },
                ),
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodyMedium,
            )
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close), Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun WordCard(
    word: ChosenWord,
    languages: List<String>,
    onChoose: (Int) -> Unit,
    onLanguage: (String) -> Unit,
    onSave: () -> Unit,
    onMore: () -> Unit,
    onGetDictionaries: () -> Unit,
    onClose: () -> Unit,
) {
    var pickLanguage by remember { mutableStateOf(false) }
    Column(Modifier.padding(start = 20.dp, top = 12.dp, end = 12.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 6.dp)) {
                Text(word.lemma, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                word.reading?.let {
                    Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(onClick = { pickLanguage = !pickLanguage }) { Text(Languages.shortLabel(word.language)) }
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close)) }
        }
        if (pickLanguage) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf(word.language) + languages).distinct().forEach { language ->
                    FilterChip(
                        selected = language == word.language,
                        onClick = {
                            pickLanguage = false
                            onLanguage(language)
                        },
                        label = { Text(Languages.displayName(language)) },
                    )
                }
            }
        }
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(end = 8.dp)) {
            Meaning(word, onGetDictionaries)
            TappableText(word, onChoose)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onMore) { Text(stringResource(R.string.overlay_more)) }
            Spacer(Modifier.weight(1f))
            if (word.status == LookupStatus.Found) {
                Button(onClick = onSave, enabled = !word.saved) {
                    Text(
                        stringResource(
                            when {
                                word.saved -> R.string.overlay_saved
                                word.known -> R.string.overlay_add_sentence
                                else -> R.string.capture_save
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun Meaning(word: ChosenWord, onGetDictionaries: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (word.status) {
        LookupStatus.Looking -> Text(" ", style = MaterialTheme.typography.titleMedium)
        LookupStatus.Found -> {
            word.senses.forEachIndexed { index, sense ->
                Text(
                    sense,
                    Modifier.padding(top = if (index == 0) 4.dp else 2.dp),
                    style = if (index == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                    color = if (index == 0) MaterialTheme.colorScheme.primary else muted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (word.fallback) {
                Text(
                    stringResource(R.string.capture_fallback, Languages.displayName("en")),
                    Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = muted,
                )
            }
        }
        LookupStatus.NotFound ->
            Text(stringResource(R.string.overlay_not_found), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
        LookupStatus.NoDictionary -> {
            Text(
                stringResource(R.string.capture_no_dictionary_pair, Languages.displayName(word.language), Languages.displayName(word.targetLanguage)),
                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = muted,
            )
            TextButton(onClick = onGetDictionaries) { Text(stringResource(R.string.capture_get_dictionaries)) }
        }
    }
}

/** The whole bubble or paragraph; tap another word to look that up. */
@Composable
private fun TappableText(word: ChosenWord, onChoose: (Int) -> Unit) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val marked = if (LocalEInkMode.current) {
        SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
    } else {
        SpanStyle(
            fontWeight = FontWeight.Bold,
            background = MaterialTheme.colorScheme.tertiaryContainer,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
    Text(
        buildAnnotatedString {
            append(word.text)
            addStyle(marked, word.range.first, word.range.last + 1)
        },
        Modifier
            .padding(top = 12.dp, bottom = 4.dp)
            .pointerInput(word.text) { detectTapGestures { at -> layout?.let { onChoose(it.getOffsetForPosition(at)) } } },
        style = MaterialTheme.typography.bodyLarge,
        onTextLayout = { layout = it },
    )
}

@Composable
private fun ModelsCard(models: OcrModels, onClose: () -> Unit) {
    val progress by models.progress.collectAsState()
    val error by models.error.collectAsState()
    val size = Formatter.formatShortFileSize(LocalContext.current, OcrModels.PACK.size)
    Column(Modifier.padding(20.dp)) {
        Text(stringResource(R.string.ocr_models_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.ocr_models_body, size), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
        error?.let {
            Text(
                stringResource(if (it == OcrModelError.Checksum) R.string.ocr_models_error_checksum else R.string.ocr_models_error_download),
                Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onClose) { Text(stringResource(R.string.action_cancel)) }
            Button(onClick = models::download, enabled = progress == null) {
                val done = progress
                Text(
                    if (done == null) {
                        stringResource(R.string.ocr_models_download, size)
                    } else {
                        stringResource(R.string.ocr_models_downloading, (done * 100).toInt())
                    },
                )
            }
        }
    }
}
