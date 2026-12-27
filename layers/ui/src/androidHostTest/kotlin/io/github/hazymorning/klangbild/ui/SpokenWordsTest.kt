package io.github.hazymorning.klangbild.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.github.hazymorning.klangbild.app.StageData
import io.github.hazymorning.klangbild.app.UiState
import io.github.hazymorning.klangbild.art.SyntheticCover
import io.github.hazymorning.klangbild.config.DisplayOptions
import io.github.hazymorning.klangbild.domain.Catalog
import io.github.hazymorning.klangbild.domain.ChapterPlace
import io.github.hazymorning.klangbild.domain.Description
import io.github.hazymorning.klangbild.domain.PlayerStatus
import io.github.hazymorning.klangbild.domain.Screen
import io.github.hazymorning.klangbild.domain.TimeText
import io.github.hazymorning.klangbild.domain.TrackInfo
import io.github.hazymorning.klangbild.domain.Transcript
import io.github.hazymorning.klangbild.render.ScreenSpec
import io.github.hazymorning.klangbild.ui.theme.AndroidGlyphs
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test

/**
 * What stands under the words of an episode and under the sentences about an episode or a book:
 * the last line names it and its chapter. An episode or a book is long, so the bar stays above it
 * beside the sentences, but not beside words to read along with.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-mdpi")
class SpokenWordsTest {
    @get:Rule
    val compose = composeRule()

    private val mdpi = ScreenSpec(960, 540, 1f)
    private val book = Catalog.book
    private val episode = Catalog.episode
    private val song = Fixtures.track(SyntheticCover.NIGHT_DRIVE)
    private val aboutBook = Description.of(Catalog.BOOK_BLURB)!!
    private var ui by mutableStateOf(UiState())
    private val peekUntil = mutableLongStateOf(0L)

    /** Shows [stage] at [position] (ms), until what changes has come to rest. */
    private fun show(stage: StageData, position: Long, display: DisplayOptions = DisplayOptions()) {
        ui = UiState(
            screen = Screen.Stage(stage.track, PlayerStatus.PLAYING, null), stage = stage, display = display, texts = Fixtures.texts,
            chapter = ChapterPlace.at(stage.track, position) { "Kapitel $it" },
        )
        compose.mainClock.advanceTimeBy(4_000)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
    }

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Fixtures.Still { KlangbildRoot(ui, mdpi, RootHooks(positionOf = { 0L }, peekUntil = peekUntil, now = { 1_000L }, glyphs = AndroidGlyphs)) }
        }
    }

    private fun stage(track: TrackInfo) = StageData(track, Fixtures.scene(track, mdpi))

    private fun says(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Whether the progress bar stands above the last line: a row across the column without a gap. */
    private fun barShows(): Boolean {
        val p = compose.pixels()
        return (376 until 420).any { y -> (530 until 876).all { x -> (p[x, y] shr 8 and 0xFF) > 10 } }
    }

    @Test
    fun `the last line names the book and its chapter, and the chapter alone where both would not fit under its bar`() {
        start()
        val described = stage(book).copy(about = aboutBook)
        show(described, 400_000L)
        assertThat(says("Der Process" + TimeText.SEPARATOR + "Verhaftung")).isTrue()
        // Too long for one line: with the bar, which runs over the chapter, its name, and without it the book's.
        show(described, 2_554_000L)
        assertThat(says("Gespräch mit Frau Grubach")).isTrue()
        assertThat(says("Der Process")).isFalse()
        show(described, 2_554_000L, DisplayOptions(progressBar = false))
        assertThat(says("Der Process")).isTrue()
        assertThat(says("Gespräch mit Frau Grubach")).isFalse()
    }

    @Test
    fun `the bar stays beside what is said about a book, and beside a transcript it comes only for a moment`() {
        start()
        val described = stage(book).copy(about = aboutBook)
        show(described, 400_000L)
        assertThat(barShows(), name = "beside the sentences").isTrue()
        show(described, 400_000L, DisplayOptions(progressBar = false))
        assertThat(barShows(), name = "with the progress bar off").isFalse()
        val read = stage(episode).copy(lyrics = Transcript.of(Catalog.episodeCues))
        show(read, 1_143_000L)
        assertThat(barShows(), name = "beside the transcript").isFalse()
        peekUntil.longValue = 10_000L
        show(read, 1_143_000L)
        assertThat(barShows(), name = "beside the transcript after a key").isTrue()
        peekUntil.longValue = 0L
        // A song is short, so beside its artist's sentences the bar comes only for a moment too.
        show(stage(song).copy(about = Fixtures.neonBio), 10_000L)
        assertThat(barShows(), name = "beside the artist's sentences").isFalse()
    }
}
