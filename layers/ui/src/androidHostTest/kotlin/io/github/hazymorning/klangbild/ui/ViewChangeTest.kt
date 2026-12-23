package io.github.hazymorning.klangbild.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import io.github.hazymorning.klangbild.app.StageData
import io.github.hazymorning.klangbild.art.SyntheticCover
import io.github.hazymorning.klangbild.domain.Catalog
import io.github.hazymorning.klangbild.domain.PlayerStatus
import io.github.hazymorning.klangbild.render.ScreenSpec
import io.github.hazymorning.klangbild.render.StageGrid
import io.github.hazymorning.klangbild.text.LocalTexts
import io.github.hazymorning.klangbild.ui.stage.StageTheater
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test

/**
 * From the single cover to the cover edge to edge and back, the cover and the column stand in
 * other places: the old lines and the larger cover, or a party's code in its place, have left
 * before the new lines come, so nothing ever stands in each other.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-mdpi")
class ViewChangeTest {
    @get:Rule
    val compose = composeRule()

    private val mdpi = ScreenSpec(960, 540, 1f)
    private val lyrics = Fixtures.lyrics(Catalog.neonLyrics)
    private var stage by mutableStateOf(stage(StageGrid.Kind.SINGLE))

    private fun stage(view: StageGrid.Kind, cover: SyntheticCover = SyntheticCover.WHITE_SPACE): StageData {
        val track = Fixtures.track(cover)
        return StageData(track, Fixtures.scene(track, mdpi, kind = view), lyrics)
    }

    @Test
    fun `the old lines have left before the new ones come`() {
        start()
        for (view in listOf(StageGrid.Kind.EDGE, StageGrid.Kind.SINGLE)) {
            stage = stage(view)
            // The old ones leave within 220 ms, and the new ones come from 480 ms on.
            assertThat(frames(30).minOf { it.lines() }, name = "the lines at their faintest on the way to $view").isLessThan(10)
            settle()
        }
    }

    @Test
    fun `the cover edge to edge has faded out where the new lines come`() {
        stage = stage(StageGrid.Kind.EDGE)
        start()
        stage = stage(StageGrid.Kind.SINGLE)
        val change = frames(75)
        assertFadesOut(change)
        // It reaches into the new column.
        val read = change.dropWhile { it.lines() > 10 }.first { it.lines() > 100 }
        assertThat(read.level(535, 60), name = "the cover under the first letters once they can be read").isLessThan(50)
    }

    @Test
    fun `a party's code fades out as the cover does, and none shows through it`() {
        stage = stage(StageGrid.Kind.EDGE, SyntheticCover.NIGHT_DRIVE)
        start(partyCode = "https://app.music-assistant.io/?join=Q4WZ8TNP")
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.mainClock.advanceTimeBy(100)
            compose.pixels().level(6, 270) > 200
        }
        compose.mainClock.advanceTimeBy(1_000)
        stage = stage(StageGrid.Kind.SINGLE, SyntheticCover.NIGHT_DRIVE)
        val change = frames(75)
        assertFadesOut(change)
        // The card is plain around the code, and so it stays while it fades.
        val spread = change.maxOf { f -> (10 until 530).maxOf { y -> Pixels.apart(f[6, y], f[6, 270]) } }
        assertThat(spread, name = "how far the card's rim is from plain").isLessThan(4)
    }

    /** Beside the single cover, where only what stood edge to edge does, it fades out evenly in [change]. */
    private fun assertFadesOut(change: List<Pixels>) {
        val rim = change.map { it.level(6, 270) }
        assertThat(rim.first(), name = "the rim before it leaves").isGreaterThan(200)
        assertThat(rim.last(), name = "the rim once it has left").isLessThan(30)
        assertThat(rim.zipWithNext { a, b -> a - b }.max(), name = "the most it loses in a frame").isLessThan(30)
    }

    private fun start(partyCode: String? = null) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalTexts provides Fixtures.texts) {
                StageTheater(
                    stage, PlayerStatus.PLAYING, partyCode = partyCode,
                    modelFor = { s -> Fixtures.lyricsModel(s.track, checkNotNull(s.lyrics), scene = s.scene) },
                )
            }
        }
        settle()
    }

    /** Lets a change land. The lyrics are set off the main thread, so the clock runs on until they stand. */
    private fun settle() {
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.mainClock.advanceTimeBy(100)
            compose.pixels().lines() > 150
        }
    }

    /** The next [count] frames of the change, one after another. */
    private fun frames(count: Int): List<Pixels> = List(count) {
        compose.mainClock.advanceTimeBy(16)
        compose.pixels()
    }

    /** How bright the lyrics are where the columns of both views stand, between the status line and the footer. */
    private fun Pixels.lines(): Int = brightest(620, 130, 940, 410)
}
