package io.github.hazymorning.klangbild.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.hazymorning.klangbild.Pictures
import io.github.hazymorning.klangbild.art.SyntheticCover
import io.github.hazymorning.klangbild.color.Appearance
import io.github.hazymorning.klangbild.render.StageGrid
import io.github.hazymorning.klangbild.text.TestTexts
import io.github.hazymorning.klangbild.text.Texts
import io.github.hazymorning.klangbild.ui.flow.FlowStage
import io.github.hazymorning.klangbild.ui.stage.Stage
import io.github.hazymorning.klangbild.ui.stage.StageModel
import org.junit.Rule
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test

/**
 * A few sentences about the artist in the text column: beside a single cover, in Cover Flow and
 * with the cover edge to edge, on both backgrounds and the cover's colors, German and English, a
 * later page, and the bar for a moment.
 */
@Category(Pictures::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class BioStageTest {
    @get:Rule
    val compose = composeRule()

    private val en = TestTexts.english()
    private val neon = Fixtures.track(SyntheticCover.NIGHT_DRIVE)

    private fun shot(name: String, model: StageModel, t: Texts = Fixtures.texts) =
        captureRoboImage("build/screenshots/bio/$name.png") { Fixtures.Still(t) { Stage(model) } }

    @Test fun dark() = shot("single_dark", Fixtures.aboutModel(neon, Fixtures.neonBio))
    @Test fun light() = shot("single_light_en", Fixtures.aboutModel(neon, Fixtures.nightBio, appearance = Appearance.LIGHT, group = "Living room", t = en), en)
    @Test fun coverColors() = shot("single_cover_colors", Fixtures.aboutModel(neon, Fixtures.neonBio, scene = Fixtures.scene(neon, coverField = true)))
    @Test fun edgeToEdge() = shot("edge_dark", Fixtures.aboutModel(neon, Fixtures.neonBio, scene = Fixtures.scene(neon, kind = StageGrid.Kind.EDGE)))

    /** Once the first page has stood long enough to read it, the next one. */
    @Test
    fun laterPage() {
        val tick = mutableLongStateOf(0L)
        val model = Fixtures.aboutModel(neon, Fixtures.neonBio)
        compose.mainClock.autoAdvance = false
        compose.setContent { Fixtures.Still { CompositionLocalProvider(LocalStageTick provides tick) { Stage(model) } } }
        repeat(20) {
            tick.longValue += 1_000_000_000L
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(100)
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onRoot().captureRoboImage("build/screenshots/bio/later_page.png")
    }

    /** After a key, the bar comes above the footer, and the page keeps clear of it. */
    @Test fun withBar() = shot("bar", Fixtures.aboutModel(neon, Fixtures.neonBio, peek = true))

    @Test
    fun coverFlow() {
        val tracks = listOf(SyntheticCover.TERRACOTTA, SyntheticCover.MOSS).map(Fixtures::track) + neon +
            listOf(SyntheticCover.WHITE_SPACE, SyntheticCover.BAUHAUS).map(Fixtures::track)
        val scenes = Fixtures.flowScenes(tracks)
        val model = Fixtures.aboutModel(neon, Fixtures.neonBio, scene = scenes[2])
        captureRoboImage("build/screenshots/bio/flow_dark.png") { Fixtures.Still { FlowStage(model, Fixtures.restingCards(scenes, 2)) } }
    }
}
