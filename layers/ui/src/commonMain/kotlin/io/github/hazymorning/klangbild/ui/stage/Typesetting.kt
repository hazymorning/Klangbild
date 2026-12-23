package io.github.hazymorning.klangbild.ui.stage

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.em
import io.github.hazymorning.klangbild.color.ScenePalette
import io.github.hazymorning.klangbild.domain.TimeText
import io.github.hazymorning.klangbild.render.StageGrid
import io.github.hazymorning.klangbild.ui.stage.Rhythm.descent
import io.github.hazymorning.klangbild.ui.stage.Rhythm.entryGap
import io.github.hazymorning.klangbild.ui.stage.Rhythm.innerGap
import io.github.hazymorning.klangbild.ui.stage.Rhythm.outerGap
import io.github.hazymorning.klangbild.ui.text.LineBalancer
import io.github.hazymorning.klangbild.ui.text.lineBalancer
import io.github.hazymorning.klangbild.ui.text.sentenceLineBreak
import io.github.hazymorning.klangbild.ui.theme.Faces
import io.github.hazymorning.klangbild.ui.theme.Fonts
import io.github.hazymorning.klangbild.ui.theme.faces
import io.github.hazymorning.klangbild.ui.theme.textType
import io.github.hazymorning.klangbild.ui.theme.titleType
import kotlin.math.roundToInt

/*
 * How the stage's text is set: the styles (one title face, one text face, three inks), the
 * title's ladder of sizes, and the plan that fits title, version, artist and album into the
 * column (balanced breaks, never inside a word, short words kept with the next).
 */

/**
 * The stage's typography: sentence case, with the hierarchy in size, weight and three inks. The
 * title is in the title face, large and light (at least 24 sp, Chinese, Japanese and Korean
 * titles 12% smaller). Everything else is in the text face (at most 21 sp): the artist a little
 * heavier, so the two balance each other, and everything else quiet. Times take the title face's
 * figures. Sizes are as designed times [scale], the grid's [io.github.hazymorning.klangbild.render.StageGrid.textScale].
 */
internal class StageStyles(palette: ScenePalette, val faces: Faces, val scale: Float = 1f) {
    val ink = palette.ink.asColor()
    val muted = palette.inkMuted.asColor()
    val quiet = palette.inkQuiet.asColor()

    /** The progress bar's fill: the artist's ink, or on the cover colors background their leading hue. */
    val barFill = palette.accent.asColor()

    /** The progress bar's groove: the title's ink, or the cover's leading hue, faint. */
    val barGroove = if (palette.accent == palette.inkMuted) ink.copy(alpha = 0.16f) else barFill.copy(alpha = 0.24f)

    /** The title at one step of [titleLadder] ([headingStyle]). */
    fun title(step: TitleStep, cjk: Boolean = false): TextStyle = faces.headingStyle(step, cjk, ink, scale)

    /** The version under the title ("Radio Edit"): a quiet subtitle at half the title's size, 17 to 21 sp. */
    fun version(titleSize: Float): TextStyle = faces.textType((titleSize * 0.5f).coerceIn(17f, 21f) * scale, 420, quiet).leftAligned()

    val work = faces.textType(17f * scale, 440, quiet, lineHeight = 23f * scale, tracking = 0.005f).leftAligned()
    val artist = faces.textType(21f * scale, 500, muted, lineHeight = 27f * scale).leftAligned()
    val artistSmall = faces.textType(19f * scale, 500, muted, lineHeight = 25f * scale).leftAligned()
    val album = faces.textType(17f * scale, 400, quiet, lineHeight = 23f * scale, tracking = 0.005f).leftAligned()

    /**
     * A few sentences about the track ([AboutText]): between the artist and the album, on balanced
     * lines. They are set without ink and drawn in the artist's ([muted]).
     */
    val about = faces.textType(18f * scale, 420, lineHeight = 26f * scale).leftAligned().merge(TextStyle(lineBreak = sentenceLineBreak))

    /** The status line and the station: 15 sp with slight tracking, since light text on dark looks tighter. */
    val label = faces.textType(15f * scale, 440, quiet, lineHeight = 20f * scale, tracking = 0.015f)

    /** Times (the clock, the progress bar's times): figures in the title face, whose digits are even. */
    val time = faces.titleType(15f * scale, 440, quiet, lineHeight = 20f * scale, tracking = 0.015f)
    /** The footer: left to right, so "Up next" stays first even before right-to-left text. */
    val footer = faces.textType(15f * scale, 440, quiet, lineHeight = 20f * scale, tracking = 0.015f).leftToRight()

    /** "Up next" differs from what follows by weight alone. */
    val footerLead = SpanStyle(fontWeight = FontWeight(560))

    /** The track's position in the queue ("3 of 45"), first in the footer: in the title face, like the clock above it. */
    val footerPlace = SpanStyle(fontFamily = time.fontFamily)

    /** A queue row's title. */
    val rowTitle = faces.textType(17f * scale, 500, muted, lineHeight = 23f * scale).leftToRight()

    /** A queue row's artists, under its title. */
    val rowArtists = label.leftToRight()

    /** Left-aligned, in the direction of its own letters. */
    private fun TextStyle.leftAligned() = merge(TextStyle(textDirection = TextDirection.Content, textAlign = TextAlign.Left))

    /** Left to right whatever its letters: what such a line holds in a right-to-left script is isolated ([isolateRightToLeft]). */
    private fun TextStyle.leftToRight() = merge(TextStyle(textDirection = TextDirection.Ltr, textAlign = TextAlign.Left))
}

/**
 * A title or the lyrics at [step], [scale] times as large, with balanced breaks. Chinese, Japanese
 * and Korean are set [CJK_SCALE] smaller, [CJK_EXTRA_LEADING] farther apart and without tracking.
 */
internal fun Faces.headingStyle(step: TitleStep, cjk: Boolean, color: Color = Color.Unspecified, scale: Float = 1f): TextStyle {
    val size = (if (cjk) step.size * CJK_SCALE else step.size) * scale
    return titleType(
        size = size,
        weight = step.weight,
        color = color,
        lineHeight = size * step.leading + if (cjk) CJK_EXTRA_LEADING * scale else 0f,
        tracking = if (cjk) 0f else step.tracking,
    ).merge(TextStyle(lineBreak = LineBreak.Heading, textDirection = TextDirection.Content, textAlign = TextAlign.Left))
}

/** Chinese, Japanese and Korean titles and lyrics are set at this share of the size: their characters stand taller than capitals. */
private const val CJK_SCALE = 0.88f

/** The lines of Chinese, Japanese and Korean titles and lyrics stand this much farther apart (sp): their characters fill most of the em. */
private const val CJK_EXTRA_LEADING = 6f

/** The stage's styles for [palette], in the composition's faces, [scale] times as large as designed. */
@Composable
internal fun rememberStageStyles(palette: ScenePalette, scale: Float): StageStyles {
    val faces = faces()
    return remember(palette, faces, scale) { StageStyles(palette, faces, scale) }
}

/**
 * One size of a title or of lyrics: [size] sp in [weight], at most [lines] lines (for a lyric line:
 * rows) [leading] times the size apart, and [tracking] em.
 */
internal class TitleStep(val size: Float, val lines: Int, val weight: Int, val leading: Float, val tracking: Float)

/**
 * Title sizes from large to small: two lines at display size, then three lines a little
 * smaller and slightly heavier so they look as strong, and four lines only as the last resort.
 * Large sizes close up a little (−1%). The line spacing leaves room for an umlaut under a
 * descender.
 */
internal val titleLadder = listOf(
    TitleStep(44f, 2, 400, 1.13f, -0.01f),
    TitleStep(40f, 2, 400, 1.13f, -0.01f),
    TitleStep(34f, 3, 420, 1.14f, -0.005f),
    TitleStep(30f, 3, 420, 1.15f, -0.005f),
    TitleStep(26f, 3, 430, 1.16f, 0f),
    TitleStep(24f, 4, 430, 1.16f, 0f),
)

/**
 * The vertical rhythm of the track's lines. A gap is the space the eye sees between two lines:
 * from the upper line's descenders to the lower line's cap height, by the faces' own measures,
 * so it is the same for every track whether its letters reach down or not. There are three, each
 * [STEP] times the one inside it, so the gaps grow with what they separate at every size of the
 * title: the lines of one entry stand an [innerGap] apart, the title an [entryGap] from the
 * artist line, and the bar an [outerGap] from the text block.
 */
internal object Rhythm {
    /** From one gap to the next larger: the golden ratio. */
    const val STEP = 1.618f

    /** The gap between two lines of [style] (px): its leading less a line's cap height and descenders. */
    fun Density.leadingGap(style: TextStyle): Float = style.lineHeight.toPx() - style.fontSize.toPx() * (Fonts.CAP_HEIGHT + Fonts.DESCENT)

    /** How far [style]'s descenders reach below its baseline (px). */
    fun Density.descent(style: TextStyle): Float = style.fontSize.toPx() * Fonts.DESCENT

    /**
     * The gap between two lines of one entry, such as the work and its title, the title and its
     * version, the artist and the album (px): the looser of their own leadings.
     */
    fun Density.innerGap(upper: TextStyle, lower: TextStyle): Float = maxOf(leadingGap(upper), leadingGap(lower))

    /** The gap from the title's entry (work, title and version) to the artist line ([credits]) (px). */
    fun Density.entryGap(title: TextStyle, credits: TextStyle): Float = STEP * innerGap(title, credits)

    /** The gap from the text block to the bar (px). */
    fun Density.outerGap(title: TextStyle, credits: TextStyle): Float = STEP * entryGap(title, credits)
}

/**
 * The text block may take at most this share of the cover's height (from the first cap height to
 * the last baseline): the cover is the heaviest element and stays clearly the tallest.
 */
internal const val BLOCK_SHARE = 0.62f

/** The measured decisions for the text block: title step and breaks, the artists fitted onto one line, and more. */
internal class TextPlan(
    /** The title as it is set on its balanced lines: in [titleStyle], within [titleConstraints]. */
    val title: AnnotatedString,
    val titleStyle: TextStyle,
    val titleLines: Int,
    val titleConstraints: Constraints,
    /**
     * The title's step in Latin letters, whose measures the gaps around the title follow: a title
     * in Japanese, Chinese or Korean, set smaller with more leading, takes the same room.
     */
    val titleRhythm: TextStyle,
    /** The styles of the block's lines. */
    val styles: StageStyles,
    /** "Radio Edit" under the title. */
    val version: String?,
    val versionStyle: TextStyle,
    val artists: String?,
    val artistStyle: TextStyle,
    /** "Album · 2024", or only the album when both don't fit. */
    val album: String?,
)

/** Measures the block anew only when what it measures changes. */
@Composable
internal fun rememberTextPlan(model: StageModel): TextPlan {
    val measurer = rememberTextMeasurer(cacheSize = 24)
    val localDensity = LocalDensity.current
    val styles = rememberStageStyles(model.scene.palette, model.scene.layout.textScale)
    return remember(model.text, model.year, model.scene.layout, styles, slotOf(model) != null, model.chapter != null, localDensity) {
        planText(model, measurer, localDensity, styles)
    }
}

private fun planText(
    model: StageModel,
    measurer: TextMeasurer,
    density: Density,
    styles: StageStyles,
): TextPlan {
    val t = model.text
    val layout = model.scene.layout
    val d = density.density
    val colW = (layout.columnWidth * d).roundToInt()
    val cjk = isMostlyCjk(t.title)
    val version = t.version
    val slotted = slotOf(model) != null

    val title = EmojiText.annotate(t.title, styles.ink)

    // Everything but the title, from the title's last baseline down (or the work line above
    // it), to know how much height the title may take.
    fun cap(style: TextStyle) = style.fontSize.value * Fonts.CAP_HEIGHT * d
    fun linesHeight(text: String, style: TextStyle, lines: Int): Float {
        val r = measurer.measure(AnnotatedString(text), style, constraints = Constraints(maxWidth = colW), maxLines = lines)
        return r.getLineBaseline(r.lineCount - 1) - r.getLineBaseline(0)
    }
    fun budget(step: TitleStep): Float = with(density) {
        val title = styles.title(step)
        var rest = 0f
        val work = t.work
        if (work != null) rest += cap(styles.work) + linesHeight(work, styles.work, 2) + descent(styles.work) + innerGap(styles.work, title)
        // Each gap starts from the descenders of the line above it. The title's entry ends a
        // title's descent below its last line, also after a version.
        if (version != null) {
            val style = styles.version(step.size)
            rest += descent(title) + innerGap(title, style) + cap(style)
        }
        rest += descent(title) + entryGap(title, styles.artist) + cap(styles.artist)
        var last = styles.artist
        if (t.album != null || model.year != null || model.chapter != null) {
            rest += descent(last) + innerGap(last, styles.album) + cap(styles.album)
            last = styles.album
        }
        if (slotted) {
            rest += descent(last) + outerGap(title, styles.artist) + (BAR_THICKNESS + BAR_LABEL_GAP) * d + cap(styles.time)
        }
        layout.columnArt * BLOCK_SHARE * d - rest
    }

    val balancer = lineBalancer(measurer)
    val choice = pickTitleSize(title, { step -> styles.title(step, cjk) }, balancer, colW, ::budget, d)
        ?: titleLadder.last().let { step -> TitleChoice(step, balancer.layout(title, styles.title(step, cjk), colW, step.lines, TextOverflow.Ellipsis)) }

    // Artists on one line: the most complete form that fits, at the artist's size, then a
    // step smaller, before anything is cut.
    val options = t.artistOptions()
    fun fits(option: String, style: TextStyle) =
        measurer.measure(AnnotatedString(option), style, maxLines = 1, softWrap = false).size.width <= colW
    var artistStyle = styles.artist
    var artists: String? = null
    for (style in listOf(styles.artist, styles.artistSmall)) {
        artists = options.firstOrNull { fits(it, style) }
        if (artists != null) {
            artistStyle = style
            break
        }
    }
    if (artists == null && options.isNotEmpty()) {
        artists = options.last()
        artistStyle = styles.artistSmall
    }
    // The album with its year. The year goes first when both don't fit.
    val albumYear = listOfNotNull(t.album, model.year?.toString()).joinToString(TimeText.SEPARATOR).ifEmpty { null }
    val album = if (albumYear != null && t.album != null && model.year != null && !fits(albumYear, styles.album)) t.album else albumYear
    return TextPlan(
        title = choice.layout.layoutInput.text,
        titleStyle = choice.layout.layoutInput.style,
        titleLines = choice.step.lines,
        titleConstraints = choice.layout.layoutInput.constraints,
        titleRhythm = styles.title(choice.step),
        styles = styles,
        version = version,
        versionStyle = styles.version(choice.step.size),
        artists = artists,
        artistStyle = artistStyle,
        album = album,
    )
}

/**
 * The lines of the text column, for transitions that treat them one by one: new lines rise one
 * after another, each [staggerMs] after the first.
 */
internal enum class TextLine(val staggerMs: Int) { WORK(0), TITLE(0), VERSION(50), ARTIST(80), ALBUM(140), SLOT(200), FOOTER(260) }

/** A line of the column as a change moves it: its [alpha] and how far it still has to rise (dp, on whole pixels). */
internal fun Modifier.lineMotion(which: TextLine, alpha: (TextLine) -> Float, rise: (TextLine) -> Float): Modifier = graphicsLayer {
    this.alpha = alpha(which).coerceIn(0f, 1f)
    translationY = (rise(which) * density).roundToInt().toFloat()
}

/** The first baseline of a text, or the bottom of anything else. */
internal fun Placeable.firstBaselineOrHeight(): Int = this[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: height

/** The last baseline of a text, or the bottom of anything else. */
internal fun Placeable.lastBaselineOrHeight(): Int = this[LastBaseline].takeIf { it != AlignmentLine.Unspecified } ?: height

/** The text column over the whole screen, dimmed by [textLevel] (a pause). */
internal fun Modifier.textColumn(textLevel: () -> Float): Modifier = fillMaxSize().graphicsLayer { this.alpha = textLevel().coerceIn(0f, 1f) }

/**
 * How far below its top the measured [slot]'s cap height stands (px): a line of text ([isText]) is
 * aligned by its own cap height, the bar by its top.
 */
internal fun Density.slotCapTop(slot: Placeable, isText: Boolean, styles: StageStyles): Int =
    if (isText) slot.firstBaselineOrHeight() - (styles.label.fontSize.toPx() * Fonts.CAP_HEIGHT).roundToInt() else 0

/**
 * How far below its top the measured [slot]'s baseline stands (px): a line of text's own
 * ([isText]), or the bar's labels', where the bar's block ends.
 */
internal fun slotBaseline(slot: Placeable, isText: Boolean): Int = if (isText) slot.firstBaselineOrHeight() else slot.height

/** Where the status line's baseline stands (px): its cap height hangs at the grid's status top. */
internal fun Density.statusBaseline(layout: StageGrid, styles: StageStyles): Int =
    (layout.statusTop * density).roundToInt() + (styles.label.fontSize.toPx() * Fonts.CAP_HEIGHT).roundToInt()

/** Where the footer's baseline stands (px): its descenders end where the column ends. */
internal fun Density.footerBaseline(layout: StageGrid, styles: StageStyles): Int =
    (layout.footerBottom * density - styles.footer.fontSize.toPx() * Fonts.DESCENT).roundToInt()

/** The title's step, and the title laid out at it as it is set: at most the step's lines, the last one ellipsized. */
internal class TitleChoice(val step: TitleStep, val layout: TextLayoutResult)

/**
 * The title at the largest step of the ladder that fits its line limit and the height it is
 * given ([budget], from its first cap height to its last baseline), with balanced line breaks.
 * At each step, a version that may only break after the dashes between a movement's sections is
 * tried first (a line may end after "Presto" and its dash, but never between "Allegro" and
 * "assai"). If only the free version fits, one step smaller is still worth it when the dash
 * version fits there. Returns null if nothing fits. [ladder] is the title's, or a shorter one.
 */
internal fun pickTitleSize(
    text: AnnotatedString,
    styleOf: (TitleStep) -> TextStyle,
    balancer: LineBalancer,
    maxW: Int,
    budget: (TitleStep) -> Float,
    density: Float,
    ladder: List<TitleStep> = titleLadder,
): TitleChoice? {
    val base = glueShortWords(glueParentheses(text))
    val dashBreaks = glueBetweenDashes(base)
    fun height(r: TextLayoutResult): Float =
        r.layoutInput.style.fontSize.value * Fonts.CAP_HEIGHT * density + (r.getLineBaseline(r.lineCount - 1) - r.getLineBaseline(0))
    // [t] at [step] if it takes no more lines than the step has, breaks only where [allowed]
    // says and fits the height. It is laid out only once the lines pass.
    fun fit(t: AnnotatedString, step: TitleStep, allowed: (IntArray) -> Boolean): TitleChoice? {
        val style = styleOf(step)
        val ends = balancer.lineEnds(t, style, maxW)
        if (ends.size > step.lines || !allowed(ends)) return null
        val r = balancer.layout(t, style, maxW, step.lines, TextOverflow.Ellipsis)
        return if (height(r) <= budget(step)) TitleChoice(step, r) else null
    }
    fun fitAtDashes(step: TitleStep) = dashBreaks?.let { d -> fit(d, step) { breaksOnlyAfterDashes(d.text, it) } }
    for ((i, step) in ladder.withIndex()) {
        fitAtDashes(step)?.let { return it }
        val free = fit(base, step) { !breaksInsideWord(base.text, it) } ?: continue
        return ladder.getOrNull(i + 1)?.let(::fitAtDashes) ?: free
    }
    return null
}

/**
 * A short word (one to three letters: "im", "de", "der", "You") stays with the word after it,
 * so no line of a title ends on it: "Spiegel / im Spiegel", never "Spiegel im / Spiegel". The
 * glue never runs on: a short word the one before already holds stays free, so the balanced
 * breaks keep their choice ("We are / never apart", not "We are never / apart").
 */
internal fun glueShortWords(text: AnnotatedString): AnnotatedString {
    val s = text.text
    val chars = s.toCharArray()
    var start = 0
    var changed = false
    var held = false
    for (i in chars.indices) {
        if (chars[i] != ' ') continue
        val word = s.substring(start, i)
        val glue = !held && word.length in 1..3 && word.all { it.isLetter() } && i + 1 < chars.size && chars[i + 1].isLetterOrDigit()
        if (glue) {
            chars[i] = NBSP
            changed = true
        }
        held = glue
        start = i + 1
    }
    return if (!changed) text else AnnotatedString(chars.concatToString(), spanStyles = text.spanStyles, paragraphStyles = text.paragraphStyles)
}

/** The no-break space, which glues words for the line breaker. */
internal const val NBSP = '\u00A0'

/** Short parentheses ([SHORT_PARENTHESES]) never break inside: "(alla marcia)" stays one piece. */
internal fun glueParentheses(text: AnnotatedString): AnnotatedString {
    val s = text.text
    if (!s.contains('(')) return text
    val chars = s.toCharArray()
    var open = -1
    for (i in chars.indices) {
        when (chars[i]) {
            '(' -> open = i
            ')' -> {
                if (open >= 0 && i - open <= SHORT_PARENTHESES) for (j in open until i) if (chars[j] == ' ') chars[j] = NBSP
                open = -1
            }
        }
    }
    return AnnotatedString(chars.concatToString(), spanStyles = text.spanStyles, paragraphStyles = text.paragraphStyles)
}

/** Parentheses at most this long (characters) stay one piece: a tempo or a nickname, not a sentence. */
private const val SHORT_PARENTHESES = 28

/** The title with every space that is not right after a dash made non-breaking, or null without dashes. */
internal fun glueBetweenDashes(text: AnnotatedString): AnnotatedString? {
    val s = text.text
    if (!s.contains("\u00A0– ")) return null
    val chars = s.toCharArray()
    for (i in chars.indices) {
        if (chars[i] == ' ' && !(i > 0 && chars[i - 1] == '–')) chars[i] = NBSP
    }
    return AnnotatedString(chars.concatToString(), spanStyles = text.spanStyles, paragraphStyles = text.paragraphStyles)
}

/** True if every line of [text] but the last ([ends], where they end) ends right after a dash (U+2013) and a space. */
private fun breaksOnlyAfterDashes(text: String, ends: IntArray): Boolean {
    for (i in 0 until ends.size - 1) {
        val end = ends[i]
        if (end < 2 || text[end - 1] != ' ' || text[end - 2] != '–') return false
    }
    return true
}

/** True if a line of [text] ([ends], where they end) ends in the middle of a word (the breaker had no better option). */
private fun breaksInsideWord(text: String, ends: IntArray): Boolean {
    for (i in 0 until ends.size - 1) {
        val end = ends[i]
        if (end <= 0 || end >= text.length) continue
        val before = text[end - 1]
        val after = text[end]
        if (before.isLetterOrDigit() && after.isLetterOrDigit()) return true
    }
    return false
}

/** True if at least half the letters of [text] are Chinese, Japanese or Korean. */
internal fun isMostlyCjk(text: String): Boolean {
    var cjk = 0
    var letters = 0
    for (ch in text) {
        if (!ch.isLetter()) continue
        letters++
        val c = ch.code
        if (c in 0x3040..0x30FF || c in 0x3400..0x4DBF || c in 0x4E00..0x9FFF || c in 0xAC00..0xD7AF || c in 0xF900..0xFAFF) cjk++
    }
    return letters > 0 && cjk * 2 >= letters
}

/**
 * The footer's track: [full] (title and artist, or title and chapter) if it fits [width] on one
 * line in [style] as [set] sets it, else [short] alone rather than a cut-off end. What is still too
 * long ends after a whole word ([fitWords]), never inside one.
 */
internal fun fitFooter(measurer: TextMeasurer, full: String, short: String?, style: TextStyle, width: Int, set: (String) -> AnnotatedString): String {
    fun fits(s: String) = measurer.measure(set(s), style, maxLines = 1, softWrap = false).size.width <= width
    return if (fits(full)) full else fitWords(short ?: full, ::fits)
}

/**
 * The footer: the track's position in the queue ([place], "3 of 45"), then "Up next" ([lead]) in
 * a heavier weight, 12 dp, and [text], what comes next (isolated if right-to-left). Without a
 * lead [text] follows the position alone, and without [text] the position stands alone.
 */
internal fun footerText(place: String?, lead: String?, text: String?, styles: StageStyles): AnnotatedString = buildAnnotatedString {
    if (place != null) {
        withStyle(styles.footerPlace) { append(place) }
        if (text != null) append(TimeText.SEPARATOR)
    }
    if (text == null) return@buildAnnotatedString
    if (lead != null) {
        withStyle(styles.footerLead) { append(lead) }
        // A no-break space widened by 0.55 em: about 12 dp at the footer's 15 sp.
        withStyle(SpanStyle(letterSpacing = 0.55.em)) { append(NBSP) }
    }
    append(isolateRightToLeft(text))
}

/**
 * How far to pull a line of [size] sp left (dp, never right): large type has more room before its
 * first stem than small type, so a title left as it is looks indented against the lines below.
 */
internal fun opticalIndent(size: Float): Float = -(0.065f * (size - 15f)).coerceAtLeast(0f)

/**
 * [text] on one line of [width] px: whole, or cut after its last whole word that leaves room
 * for an ellipsis ("Conversation with Mrs. Grubach, then …"). A single word too long for the
 * line is left to the line's own ellipsis.
 */
internal fun fitWords(measurer: TextMeasurer, text: String, style: TextStyle, width: Int): String =
    fitWords(text) { s -> measurer.measure(AnnotatedString(s), style, maxLines = 1, softWrap = false).size.width <= width }

/** [text] whole if it [fits], else cut after its last whole word that leaves room for an ellipsis (as above). */
internal fun fitWords(text: String, fits: (String) -> Boolean): String {
    if (fits(text)) return text
    return cutAfterWord(text, cut = { "${text.substring(0, it)}$NBSP…" }, fits = fits) ?: text
}

/**
 * [text] cut after its last whole word that [fits]: [cut] makes the cut of its first that many
 * characters, with the ellipsis. A cut never ends on what [trimBeforeEllipsis] trims, and with
 * [closeParentheses] it ends before a parenthesis it would leave open. Null when none fits.
 */
internal fun <T : Any> cutAfterWord(text: String, closeParentheses: Boolean = false, cut: (Int) -> T, fits: (T) -> Boolean): T? {
    var end = text.length
    while (true) {
        end = text.lastIndexOfAny(charArrayOf(' ', NBSP), end - 1)
        if (end <= 0) return null
        var head = text.substring(0, end)
        if (closeParentheses && head.count { it == '(' } > head.count { it == ')' }) head = head.substring(0, head.lastIndexOf('('))
        head = trimBeforeEllipsis(head)
        if (head.isEmpty()) continue
        val c = cut(head.length)
        if (fits(c)) return c
    }
}

/** [head] without the spaces, dashes and separators it ends on, so a cut never ends on them. */
internal fun trimBeforeEllipsis(head: String): String = head.trimEnd(' ', NBSP, '–', '·', ',', ':', ';')
