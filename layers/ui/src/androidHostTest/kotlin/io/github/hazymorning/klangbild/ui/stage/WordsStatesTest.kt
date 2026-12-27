package io.github.hazymorning.klangbild.ui.stage

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotSameInstanceAs
import assertk.assertions.isSameInstanceAs
import io.github.hazymorning.klangbild.app.StageData
import io.github.hazymorning.klangbild.art.SyntheticCover
import io.github.hazymorning.klangbild.domain.Catalog
import io.github.hazymorning.klangbild.render.ScreenSpec
import io.github.hazymorning.klangbild.render.StageGrid
import io.github.hazymorning.klangbild.ui.Fixtures
import io.github.hazymorning.klangbild.ui.theme.Faces
import kotlinx.coroutines.test.TestScope
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The words a theater keeps: a change of the view shows two columns with the same words for a
 * moment, so each has a state of its own, and the pages in the new one go on where they stood.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class WordsStatesTest {
    private val states = WordsStates(TestScope())
    private val track = Fixtures.track(SyntheticCover.NIGHT_DRIVE)
    private val lyrics = Fixtures.lyrics(Catalog.neonLyrics)
    private val about = Fixtures.neonBio
    private val faces = Faces(emptyList())
    private val wide = column(StageGrid.Kind.SINGLE)
    private val narrow = column(StageGrid.Kind.EDGE)

    @Test
    fun `each column has its own lyrics and pages, and the pages one clock`() {
        val words = states.of(lyrics, wide)
        assertThat(states.of(lyrics, narrow)).isNotSameInstanceAs(words)
        assertThat(states.of(lyrics, column(StageGrid.Kind.SINGLE))).isSameInstanceAs(words)
        val pages = states.of("stage", about, wide)
        val others = states.of("stage", about, narrow)
        assertThat(others).isNotSameInstanceAs(pages)
        assertThat(others.clock).isSameInstanceAs(pages.clock)
        // The next song of the same artist begins with the first page.
        assertThat(states.of("next stage", about, wide).clock).isNotSameInstanceAs(pages.clock)
    }

    @Test
    fun `the words of a stage go with it`() {
        val words = states.of(lyrics, wide)
        val pages = states.of(scene(wide).key, about, wide)
        states.keep(StageData(track, scene(wide), lyrics), null)
        assertThat(states.of(lyrics, wide)).isSameInstanceAs(words)
        assertThat(states.of(scene(wide).key, about, wide)).isNotSameInstanceAs(pages)
        states.keep(StageData(track, scene(wide), about = about), null)
        assertThat(states.of(lyrics, wide)).isNotSameInstanceAs(words)
    }

    @Test
    fun `lyrics that come back to a column stand where the track is by then`() {
        val left = states.of(lyrics, wide)
        // While the view changes, both columns show.
        states.keep(StageData(track, scene(narrow), lyrics), StageData(track, scene(wide), lyrics))
        assertThat(states.of(lyrics, wide)).isSameInstanceAs(left)
        states.keep(StageData(track, scene(narrow), lyrics), null)
        assertThat(states.of(lyrics, wide)).isNotSameInstanceAs(left)
    }

    @Test
    fun `pages that come back to a column go on by the same clock`() {
        val stage = scene(wide).key
        val left = states.of(stage, about, wide)
        val clock = states.of(stage, about, narrow).clock
        states.keep(StageData(track, scene(narrow), about = about), null)
        assertThat(states.of(stage, about, wide)).isNotSameInstanceAs(left)
        assertThat(states.of(stage, about, wide).clock).isSameInstanceAs(clock)
    }

    @Test
    fun `the pages stand only while the track plays and nothing covers them`() {
        val clock = AboutClock()
        fun stood(ms: Long, playing: Boolean = true) = clock.stood(ms * 1_000_000, playing)
        assertThat(stood(1_000_000)).isEqualTo(0)
        assertThat(stood(1_000_030)).isEqualTo(30)
        // The column that leaves reads it in the same frame.
        assertThat(stood(1_000_030)).isEqualTo(30)
        assertThat(stood(1_000_530, playing = false)).isEqualTo(30)
        assertThat(stood(1_000_560)).isEqualTo(60)
        // The settings were open for a minute.
        assertThat(stood(1_060_560)).isEqualTo(60)
        assertThat(stood(1_060_590)).isEqualTo(90)
    }

    private fun column(kind: StageGrid.Kind) = ColumnLook(StageGrid(ScreenSpec(960, 540, 1f), kind), 1f, faces)

    private fun scene(column: ColumnLook) = Fixtures.scene(track, column.layout.screen, kind = column.layout.kind)
}
