package io.github.hazymorning.klangbild.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import io.github.hazymorning.klangbild.color.Appearance
import io.github.hazymorning.klangbild.domain.SetupReason
import io.github.hazymorning.klangbild.render.ArtworkScene
import io.github.hazymorning.klangbild.render.SceneBuilder
import io.github.hazymorning.klangbild.render.ScreenSpec
import io.github.hazymorning.klangbild.render.StageGrid
import io.github.hazymorning.klangbild.setup.Logo
import io.github.hazymorning.klangbild.setup.SetupInfo
import io.github.hazymorning.klangbild.text.Strings
import io.github.hazymorning.klangbild.ui.stage.CoverLayer
import io.github.hazymorning.klangbild.ui.stage.BaseWall
import io.github.hazymorning.klangbild.ui.stage.Rhythm
import io.github.hazymorning.klangbild.ui.stage.WallLayer
import io.github.hazymorning.klangbild.ui.stage.asColor
import io.github.hazymorning.klangbild.ui.text.BalancedText
import io.github.hazymorning.klangbild.ui.text.lineBalancer
import io.github.hazymorning.klangbild.ui.text.sentenceLineBreak
import io.github.hazymorning.klangbild.ui.theme.Fonts
import io.github.hazymorning.klangbild.ui.theme.faces
import io.github.hazymorning.klangbild.ui.theme.textType
import io.github.hazymorning.klangbild.ui.theme.titleType
import kotlin.math.roundToInt

/** What the setup screen shows besides its text. */
object SetupArt {
    /** The setup screen's scene: the QR card ([QrCard]) as its cover, in the light a cover has. */
    fun scene(info: SetupInfo?, screen: ScreenSpec, appearance: Appearance = Appearance.DARK): ArtworkScene {
        val layout = StageGrid(screen)
        // Rounded as the scene sizes its cover, so the card is never resampled.
        val px = (layout.art * screen.density).roundToInt()
        val card = QrCard.of(info?.qr, px, appearance)
        return SceneBuilder.build("setup|${info?.url}|${info?.code}", card, null, null, screen, appearance)
    }

    /** "http://192.168.1.23:8765" → "192.168.1.23:8765" (what people actually type). */
    fun shortUrl(url: String): String = url.removePrefix("http://").removePrefix("https://").trimEnd('/')
}

/**
 * Setup: the QR code stands where the artwork would, in the same light, and beside it, under the
 * logo, two sentences say what to do. The six-digit code, which the setup page asks for when its
 * address is typed by hand, is set large. Code and text stand as one group in the middle of the
 * screen: as much room left of the code as right of the longest line. The column is spaced and
 * centered on the card as the stage's text block is, so the card stays the larger of the two.
 */
@Composable
fun SetupScreen(
    reason: SetupReason,
    info: SetupInfo?,
    scene: ArtworkScene,
    modifier: Modifier = Modifier,
) {
    val p = scene.palette
    val layout = scene.layout
    val faces = faces()
    val label = faces.textType(15f, 500, p.inkQuiet.asColor(), tracking = 0.01f)
    val body = faces.textType(19f, 420, p.inkMuted.asColor(), lineHeight = 27f).merge(TextStyle(lineBreak = sentenceLineBreak))
    val t = texts()
    // The setup strings carry no-break spaces, so a short word that opens a sentence never ends
    // a line and articles and adjectives stay with their noun.
    val lead = t[
        when (reason) {
            SetupReason.FIRST_RUN -> Strings.setupFirstRun
            SetupReason.AUTH_FAILED -> Strings.setupRejected
            SetupReason.REQUESTED -> Strings.setupChange
        },
    ]
    val text = t[
        when (reason) {
            SetupReason.FIRST_RUN -> Strings.setupText
            SetupReason.AUTH_FAILED -> Strings.setupTextRejected
            SetupReason.REQUESTED -> Strings.setupTextRequested
        },
    ]
    val hint = if (reason == SetupReason.REQUESTED) t[Strings.setupBack] else null
    val address = info?.url?.let { url ->
        buildAnnotatedString {
            append(t[Strings.setupInBrowser])
            append(" ")
            // A little air between the figures, so the dots stay visible from the sofa.
            withStyle(SpanStyle(letterSpacing = 0.03.em)) { append(SetupArt.shortUrl(url)) }
        }
    } ?: AnnotatedString(t[Strings.setupNoNetwork])
    // Until the code is drawn its line stays empty but keeps its height.
    val code = info?.code?.chunked(3)?.joinToString(" ") ?: "\u00A0"
    val leadStyle = faces.textType(21f, 520, p.inkMuted.asColor(), lineHeight = 27f).merge(TextStyle(lineBreak = sentenceLineBreak))
    val codeStyle = faces.titleType(44f, 400, p.ink.asColor(), tracking = 0.01f)
    val addressStyle = body.copy(color = p.inkQuiet.asColor())
    // How wide the text really is: its longest line, as it breaks in the column (the lead, the
    // text and the address on balanced lines).
    val measurer = rememberTextMeasurer()
    val widest = with(LocalDensity.current) {
        remember(reason, info, layout, this, t, faces) {
            val column = layout.columnWidth.dp.roundToPx()
            val balancer = lineBalancer(measurer)
            val plain = measurer.measure(AnnotatedString(code), codeStyle, constraints = Constraints(maxWidth = column))
            val balanced = listOf(AnnotatedString(lead) to leadStyle, AnnotatedString(text) to body, address to addressStyle)
                .map { (s, style) -> balancer.layout(s, style, column) }
            (balanced + plain)
                .maxOf { r -> (0 until r.lineCount).maxOf { r.getLineRight(it) - r.getLineLeft(it) } }
                .toDp().value
                .coerceAtLeast(LOGO_WIDTH)
        }
    }
    // The group moves right by half of what the column leaves empty.
    val shift = ((layout.columnWidth - widest) / 2f).coerceAtLeast(0f)
    Box(modifier.fillMaxSize()) {
        BaseWall(p.wall.asColor())
        // By whole pixels, so the card's modules stay sharp.
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = shift.dp.roundToPx().toFloat() }) {
            WallLayer(scene)
            CoverLayer(scene)
            Layout(
                modifier = Modifier.fillMaxSize(),
                content = {
                    SetupLogo(p.appearance)
                    BalancedText(AnnotatedString(lead), leadStyle)
                    BalancedText(AnnotatedString(text), body)
                    BasicText(t[Strings.setupCode], style = label)
                    BasicText(code, style = codeStyle)
                    BalancedText(address, addressStyle)
                    if (hint != null) BasicText(hint, style = label)
                },
            ) { measurables, constraints ->
                val column = Constraints(maxWidth = layout.columnWidth.dp.roundToPx())
                val logo = measurables.first().measure(column)
                val texts = measurables.drop(1).map { it.measure(column) }
                // Each text's style and the gap from the descenders above it to its cap height,
                // the logo's lowest point counting as descenders.
                val lines = with(Rhythm) {
                    listOfNotNull(
                        leadStyle to outerGap(leadStyle, body),
                        body to entryGap(leadStyle, body),
                        label to outerGap(leadStyle, body),
                        codeStyle to innerGap(label, codeStyle),
                        addressStyle to entryGap(codeStyle, addressStyle),
                        hint?.let { label to outerGap(leadStyle, body) },
                    )
                }
                val tops = IntArray(texts.size)
                var above = logo.height.toFloat()
                var lastBaseline = 0
                texts.forEachIndexed { i, text ->
                    val (style, gap) = lines[i]
                    val size = style.fontSize.toPx()
                    tops[i] = (above + gap + size * Fonts.CAP_HEIGHT).roundToInt() - text[FirstBaseline]
                    lastBaseline = tops[i] + text[LastBaseline]
                    above = lastBaseline + size * Fonts.DESCENT
                }
                // Centered on the card from the logo's top to the last baseline, as the stage
                // centers its text block.
                val x = (layout.columnLeft * density).roundToInt()
                val y = (layout.textCenter * density - lastBaseline / 2f).roundToInt()
                layout(constraints.maxWidth, constraints.maxHeight) {
                    logo.place(x, y)
                    texts.forEachIndexed { i, text -> text.place(x, y + tops[i]) }
                }
            }
        }
    }
}

/** The logo over the text, its right half faint: in the card's paper and white on the dark background, in the card's ink on the light one. */
@Composable
private fun SetupLogo(appearance: Appearance) {
    val (lead, quiet) = remember { listOf(Logo.LEAD, Logo.QUIET).map { PathParser().parsePathString(it).toPath() } }
    val dark = appearance == Appearance.DARK
    val leadColor = (if (dark) Logo.LEAD_ON_DARK else Logo.LEAD_ON_LIGHT).asColor()
    val quietColor = (if (dark) Logo.QUIET_ON_DARK else Logo.QUIET_ON_LIGHT).asColor()
    Canvas(Modifier.size(LOGO_WIDTH.dp, (LOGO_WIDTH * Logo.HEIGHT / Logo.WIDTH).dp)) {
        scale(size.width / Logo.WIDTH, pivot = Offset.Zero) {
            drawPath(lead, leadColor)
            drawPath(quiet, quietColor)
        }
    }
}

/** How wide the logo stands over the text (dp), so its name is as large as the smallest text. */
private const val LOGO_WIDTH = 64f
