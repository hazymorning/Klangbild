package io.github.hazymorning.klangbild.ui.stage

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isBetween
import assertk.assertions.isCloseTo
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThan
import assertk.assertions.isTrue
import io.github.hazymorning.klangbild.art.SyntheticCover
import io.github.hazymorning.klangbild.domain.LyricLine
import io.github.hazymorning.klangbild.domain.LyricPlace
import io.github.hazymorning.klangbild.domain.Lyrics
import io.github.hazymorning.klangbild.ui.Fixtures
import io.github.hazymorning.klangbild.ui.composeRule
import io.github.hazymorning.klangbild.ui.pixels
import io.github.hazymorning.klangbild.ui.theme.Faces
import io.github.hazymorning.klangbild.ui.theme.faces
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * How the words stand and move in a column. An episode's transcript is set a stretch at a time, and
 * the viewer can't tell: every line stands where it would with all of them set.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LyricsStateTest {
    @get:Rule
    val compose = composeRule()

    private lateinit var resolver: FontFamily.Resolver
    private lateinit var faces: Faces

    /** [lines] lines of one to three rows, two seconds each. */
    private fun text(lines: Int) = Lyrics(
        List(lines) { LyricLine(it * 2_000L, "Zeile $it" + " und noch ein paar Worte".repeat(it % 3)) },
        breaks = emptyList(),
    )

    private fun plan(lyrics: Lyrics, lines: IntRange?) =
        planLyrics(lyrics, lines, columnWidth = 354f, room = 160f, TextMeasurer(resolver, Density(1f), LayoutDirection.Ltr, cacheSize = 0), 1f, faces)

    private fun at(index: Int) = LyricPlace(index, lit = true)

    @Test
    fun `a transcript is set around its place`() {
        val long = text(1_000)
        val stretch = long.stretchAround(500)
        assertThat(500 in stretch).isTrue()
        assertThat(stretch.count()).isLessThan(100)
        assertThat(long.stretchAround(0).first).isEqualTo(0)
        assertThat(long.stretchAround(999).last).isEqualTo(999)
    }

    @Test
    fun `a stretch stands as the whole text does`() {
        compose.setContent { faces = faces(); resolver = LocalFontFamilyResolver.current }
        compose.waitForIdle()
        val long = text(400)
        val whole = plan(long, long.lines.indices)
        val before = plan(long, long.stretchAround(100))
        val after = plan(long, long.stretchAround(140)).inPlaceOf(before, at(140))
        for (stretch in listOf(before, after)) {
            assertThat(stretch.rows.size).isEqualTo(whole.rows.count { it.line in stretch.lines })
            for (i in stretch.lines) {
                assertThat(stretch.center(at(i)) - stretch.center(at(140)), "line $i").isCloseTo(whole.center(at(i)) - whole.center(at(140)), 0.05f)
            }
        }
        // The line both have stands where it stood.
        assertThat(after.center(at(141))).isCloseTo(before.center(at(141)), 0.05f)
    }

    @Test
    fun `the words glide through a long text and jump anywhere in it`() {
        val long = text(1_000)
        var place by mutableStateOf(at(0))
        lateinit var state: LyricsState
        compose.mainClock.autoAdvance = false
        compose.setContent {
            faces = faces()
            resolver = LocalFontFamilyResolver.current
            val scope = rememberCoroutineScope()
            state = remember { LyricsState(long, scope) }
            LaunchedEffect(Unit) { state.follow({ place }) { plan(long, long.stretchAround(it.index)) } }
        }
        fun advance(ms: Long) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(ms)
        }
        fun go(index: Int): LyricsPlan {
            place = at(index)
            advance(1_500)
            val plan = state.plan!!
            assertThat(state.scroll.value, "line $index").isCloseTo(plan.center(place), 0.05f)
            // The lines around it are there, and so are those that come next.
            assertThat((index - 5).coerceAtLeast(0) in plan.lines && (index + 5).coerceAtMost(999) in plan.lines, "around line $index").isTrue()
            return plan
        }
        advance(100)
        var stretches = 1
        var last = state.plan
        for (i in 1..150) {
            place = at(i)
            advance(100)
            // One line on is a glide, also where a new stretch is set.
            assertThat(state.jump.value, "line $i").isEqualTo(1f)
            val plan = go(i)
            if (plan !== last) stretches++
            last = plan
        }
        assertThat(stretches).isBetween(3, 6)
        for (i in listOf(900, 880, 999, 0, 500)) go(i)
    }

    @Test
    fun `words that are set only after the column has come in fade in`() {
        val model = Fixtures.lyricsModel(Fixtures.track(SyntheticCover.NIGHT_DRIVE), text(60))
        var words by mutableStateOf<ColumnWords?>(null)
        var drawn = 0f
        compose.mainClock.autoAdvance = false
        compose.setContent {
            WordsColumn(model, rememberStageStyles(model.scene.palette, 1f), Modifier, alpha = { 1f }, rise = { 0f }, textLevel = { 1f }, shift = { 0f }, words)
        }
        compose.pixels()
        words = ColumnWords { _, _, alpha -> drawn = alpha }
        val strengths = List(6) {
            compose.mainClock.advanceTimeBy(100)
            compose.pixels()
            drawn
        }
        assertThat(strengths.first()).isLessThan(0.3f)
        assertThat(strengths).isEqualTo(strengths.sorted())
        assertThat(strengths.last()).isEqualTo(1f)
    }

    @Test
    fun `a jump ends also when the text that began it has gone`() {
        val song = text(60)
        var place by mutableStateOf(at(0))
        var shown by mutableStateOf(true)
        lateinit var state: LyricsState
        compose.mainClock.autoAdvance = false
        compose.setContent {
            faces = faces()
            resolver = LocalFontFamilyResolver.current
            val scope = rememberCoroutineScope()
            state = remember { LyricsState(song, scope) }
            if (shown) LaunchedEffect(Unit) { state.follow({ place }) { plan(song, null) } }
        }
        fun advance(ms: Long) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(ms)
        }
        advance(100)
        place = at(40)
        advance(200)
        assertThat(state.jump.value).isBetween(0.01f, 0.99f)
        shown = false
        advance(2_000)
        assertThat(state.jump.value).isEqualTo(1f)
    }

    @Test
    fun `a page's turn ends also when the text that began it has gone`() {
        var shown by mutableStateOf(true)
        lateinit var state: AboutState
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val scope = rememberCoroutineScope()
            state = remember { AboutState(Fixtures.neonBio, scope) }
            if (shown) LaunchedEffect(Unit) { for (page in 0..1) state.turnTo(page) }
        }
        fun advance(ms: Long) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(ms)
        }
        advance(500)
        assertThat(state.turn.value).isBetween(0.01f, 0.99f)
        shown = false
        advance(2_000)
        assertThat(state.turn.value).isEqualTo(1f)
    }
}
