package io.github.hazymorning.klangbild.ui.stage

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.hazymorning.klangbild.domain.About
import io.github.hazymorning.klangbild.domain.AboutPacing
import io.github.hazymorning.klangbild.render.StageGrid
import io.github.hazymorning.klangbild.ui.LocalStill
import io.github.hazymorning.klangbild.ui.Motion
import io.github.hazymorning.klangbild.ui.rememberTick
import io.github.hazymorning.klangbild.ui.text.LineBalancer
import io.github.hazymorning.klangbild.ui.text.lineBalancer
import io.github.hazymorning.klangbild.ui.theme.Fonts
import io.github.hazymorning.klangbild.ui.theme.faces
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/*
 * A few sentences about the song's artist, the podcast episode or the book in the text column,
 * while [StageModel.about] is set. A page of them stands where the text block does, centered on
 * the cover from its first cap height to its last baseline, on balanced lines in the artist's
 * ink. Each page stands as long as it takes to read at leisure ([AboutPacing]), counted while the
 * track plays, so a jump in the track turns no page. The next one comes once the one before has
 * faded, rising into place as new lines do. The status line keeps its place, the track itself
 * stands in the footer, and the progress bar above it: beside an artist only for a moment after a
 * key, as beside the lyrics, so the pages always leave room for it. The pages are set once, off
 * the main thread; a frame only fades them.
 */

/** A page as set for the column: its lines, and how long it is for [AboutPacing]. */
internal class AboutPage(val layout: TextLayoutResult, val chars: Int)

/**
 * [about] in pages for a column [width] px wide, each at most [rows] lines in [style] ([balancer]):
 * as many whole sentences as fit, the next page going on where one ends, and a paragraph always
 * starting a page. A sentence too long for a page goes on on the next after the last word that fits.
 */
internal fun planAbout(about: About, style: TextStyle, width: Int, rows: Int, balancer: LineBalancer): List<AboutPage> {
    val pages = ArrayList<AboutPage>()
    for (sentences in about.paragraphs) {
        val text = sentences.joinToString(" ")
        // Where each sentence ends in the paragraph.
        val ends = IntArray(sentences.size)
        var offset = 0
        for ((i, s) in sentences.withIndex()) {
            offset += s.length
            ends[i] = offset
            offset++
        }
        var start = 0
        while (start < text.length) {
            val rest = balancer.layout(AnnotatedString(text.substring(start)), style, width)
            if (rest.lineCount <= rows) {
                pages += AboutPage(rest, text.length - start)
                break
            }
            // As far as the rows reach, back to a sentence's end, or else to a word's.
            fun before(limit: Int): Int = ends.lastOrNull { it in (start + 1)..limit } ?: text.lastIndexOf(' ', limit).takeIf { it > start } ?: limit
            var cut = before(start + rest.getLineEnd(rows - 1, visibleEnd = true))
            var page = balancer.layout(AnnotatedString(text.substring(start, cut)), style, width)
            // Balanced lines may need a row more than the whole paragraph's: a sentence or a word less.
            while (page.lineCount > rows && cut > start + 1) {
                cut = before(cut - 1)
                page = balancer.layout(AnnotatedString(text.substring(start, cut)), style, width)
            }
            pages += AboutPage(page, cut - start)
            start = cut
            while (start < text.length && text[start] == ' ') start++
        }
    }
    return pages
}

/**
 * How many lines a page may have in [style]: no more than the text block may take ([BLOCK_SHARE]),
 * and with a line's room to spare to the status line and to the progress bar above the footer
 * ([room]).
 */
internal fun aboutRows(layout: StageGrid, style: TextStyle, room: WordsRoom): Int {
    val line = style.lineHeight.value
    val cap = style.fontSize.value * Fonts.CAP_HEIGHT
    val most = minOf(layout.columnArt * BLOCK_SHARE, 2f * (room.around(slot = 1f) - line))
    return (((most - cap) / line).toInt() + 1).coerceAtLeast(1)
}

/** How long the pages about a track have stood while it played, whichever column they stood in. */
internal class AboutClock {
    private var stoodMs = 0L

    /** The frame they were last seen in. */
    private var seenNs = 0L

    /**
     * How long they have stood (ms) in the frame at [frameNs]: longer by the time since the frame
     * before if the track is [playing]. A long gap, in which the settings covered them, doesn't count.
     */
    fun stood(frameNs: Long, playing: Boolean): Long {
        val sinceMs = (frameNs - seenNs) / 1_000_000
        seenNs = frameNs
        if (playing && sinceMs <= LONGEST_GAP_MS) stoodMs += sinceMs
        return stoodMs
    }
}

/**
 * A stage's pages about its track in one column, kept while its text shows or leaves: how they
 * are set, the page that stands by [clock], and the one before while it fades. The theater keeps
 * them ([WordsStates]), so a page that leaves in a change goes from where it stood, and [scope]
 * is its own, so a page's turn ends also when the text that began it has gone.
 */
@Stable
internal class AboutState(val about: About, private val scope: CoroutineScope, val clock: AboutClock = AboutClock()) {
    /** The pages as set, once they are. */
    var pages by mutableStateOf<List<AboutPage>?>(null)

    /** The page that stands, -1 until the first does. */
    var shown by mutableIntStateOf(-1)
        private set

    /** The page before, while it fades as [turn] runs from 0 to 1. */
    var before by mutableIntStateOf(-1)
        private set

    val turn = Animatable(1f)

    /** Turns to [page], the one whose turn it is. */
    suspend fun turnTo(page: Int) {
        when {
            page == shown -> Unit
            // The first page stands at once: the column's own change brings it.
            shown < 0 -> shown = page
            else -> {
                before = shown
                shown = page
                turn.snapTo(0f)
                scope.launch { turn.animateTo(1f, tween(PAGE_TURN_MS, easing = LinearEasing)) }
            }
        }
    }
}

/** The text column with a page about the track in its middle ([TextLayer] while [StageModel.about] is set). */
@Composable
internal fun AboutText(
    model: StageModel,
    about: About,
    modifier: Modifier,
    alpha: (TextLine) -> Float,
    rise: (TextLine) -> Float,
    textLevel: () -> Float,
    shift: () -> Float,
) {
    val layout = model.scene.layout
    val styles = rememberStageStyles(model.scene.palette, layout.textScale)
    val style = styles.about
    val rows = remember(layout, styles) { aboutRows(layout, style, WordsRoom(layout, styles)) }
    val scope = rememberCoroutineScope()
    val column = ColumnLook(layout, LocalDensity.current.density, faces())
    val state = LocalWordsStates.current?.of(model.scene.key, about, column) ?: remember(about, column) { AboutState(about, scope) }
    val pages = rememberAboutPages(state, layout.columnWidth, rows, style)
    // The pages take turns on the stage's tick (in a still, the first one stands).
    val playing by rememberUpdatedState(model.playing && model.current)
    val tick = rememberTick(fast = model.playing)
    if (pages != null) {
        LaunchedEffect(state, pages) {
            val chars = IntArray(pages.size) { pages[it].chars }
            val restMs = if (model.spoken) SPOKEN_REST_MS else 0L
            snapshotFlow { tick.value }
                .map { AboutPacing.pageAt(state.clock.stood(it, playing), chars, restMs) }
                .distinctUntilChanged()
                .collect { state.turnTo(it) }
        }
    }
    val ink = styles.muted
    val words = pages?.let { p ->
        ColumnWords { x, center, a ->
            val left = x.toFloat()
            val t = state.turn.value
            val gone = Motion.phase(t, 0f, OUT_SHARE)
            val come = Motion.phase(t, IN_SHARE, 1f)
            p.getOrNull(state.before)?.takeIf { t < 1f }?.let { drawPage(it, left, center, a * (1f - gone), 0f, style, ink) }
            p.getOrNull(state.shown)?.let { drawPage(it, left, center, a * come, Motion.RISE_DP * (1f - come), style, ink) }
        }
    }
    WordsColumn(model, styles, modifier, alpha, rise, textLevel, shift, words)
}

/**
 * [state]'s pages as set in [style] for a column [columnWidth] dp wide, each at most [rows] lines
 * ([planAbout]): at once in a still, else off the main thread (nothing until then). They are set
 * without ink, so a new palette keeps them.
 */
@Composable
private fun rememberAboutPages(state: AboutState, columnWidth: Float, rows: Int, style: TextStyle): List<AboutPage>? {
    val density = LocalDensity.current.density
    val resolver = LocalFontFamilyResolver.current
    fun plan() = planAbout(
        state.about, style, (columnWidth * density).roundToInt(), rows,
        lineBalancer(TextMeasurer(resolver, Density(density), LayoutDirection.Ltr, cacheSize = 0)),
    )
    if (LocalStill.current) return remember(state) { state.pages ?: plan().also { state.pages = it } }
    LaunchedEffect(state) { state.pages = state.pages ?: withContext(Dispatchers.Default) { plan() } }
    return state.pages
}

/**
 * [page], set in [style], from [x] in [ink], centered on [center] (px) from its first cap height
 * to its last baseline, [riseDp] lower, at [alpha].
 */
private fun DrawScope.drawPage(page: AboutPage, x: Float, center: Float, alpha: Float, riseDp: Float, style: TextStyle, ink: Color) {
    if (alpha <= 0.002f) return
    val l = page.layout
    val cap = style.fontSize.toPx() * Fonts.CAP_HEIGHT
    val first = l.getLineBaseline(0)
    val last = l.getLineBaseline(l.lineCount - 1)
    val top = (center - (first - cap + last) / 2f + riseDp * density).roundToInt().toFloat()
    drawText(l, color = ink, topLeft = Offset(x, top), alpha = alpha)
}

/** A page turns over this long (ms): the one before fades out, then the next fades in. */
private const val PAGE_TURN_MS = 1_400

/** The longest time between two ticks that counts for the pages (ms): well over a tick at rest, which comes twice a second. */
private const val LONGEST_GAP_MS = 2_000

/** What a book or an episode is about needs reading once: the first page then rests this long before the others come again (ms). */
private const val SPOKEN_REST_MS = 5 * 60_000L

/** The page before is gone this share into a turn, and the next comes from this share on. */
private const val OUT_SHARE = 0.35f
private const val IN_SHARE = 0.45f
