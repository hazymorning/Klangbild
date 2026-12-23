package io.github.hazymorning.klangbild.ui

import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.hazymorning.klangbild.Pictures
import io.github.hazymorning.klangbild.app.FlowData
import io.github.hazymorning.klangbild.app.FlowEntry
import io.github.hazymorning.klangbild.app.StageData
import io.github.hazymorning.klangbild.app.UiState
import io.github.hazymorning.klangbild.art.SyntheticCover
import io.github.hazymorning.klangbild.color.Appearance
import io.github.hazymorning.klangbild.config.DisplayOptions
import io.github.hazymorning.klangbild.config.QueueDisplay
import io.github.hazymorning.klangbild.domain.About
import io.github.hazymorning.klangbild.domain.Catalog
import io.github.hazymorning.klangbild.domain.ChapterPlace
import io.github.hazymorning.klangbild.domain.Description
import io.github.hazymorning.klangbild.domain.Lyrics
import io.github.hazymorning.klangbild.domain.PlayerStatus
import io.github.hazymorning.klangbild.domain.Screen
import io.github.hazymorning.klangbild.domain.TimeText
import io.github.hazymorning.klangbild.domain.TrackInfo
import io.github.hazymorning.klangbild.domain.Transcript
import io.github.hazymorning.klangbild.render.ScreenSpec
import io.github.hazymorning.klangbild.render.StageGrid
import io.github.hazymorning.klangbild.text.Strings
import io.github.hazymorning.klangbild.text.TestTexts
import io.github.hazymorning.klangbild.text.Texts
import io.github.hazymorning.klangbild.ui.flow.FlowStage
import io.github.hazymorning.klangbild.ui.stage.Stage
import io.github.hazymorning.klangbild.ui.stage.StageModel
import io.github.hazymorning.klangbild.ui.stage.StageTexts
import io.github.hazymorning.klangbild.ui.theme.AndroidGlyphs
import org.junit.Rule
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test

/**
 * Audiobooks and podcasts on the stage: the chapter in the album's place, the bar over the chapter,
 * speed and sleep timer in words. And as the root shows them, an episode's transcript to read
 * along with, and a few sentences about the episode or the book above the bar.
 */
@Category(Pictures::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SpokenStageTest {
    @get:Rule
    val compose = composeRule()

    private fun shot(name: String, model: StageModel) =
        captureRoboImage("build/screenshots/spoken/$name.png") { Fixtures.Still { Stage(model) } }

    private val en = TestTexts.english()
    private val book = Catalog.book
    private val episode = Catalog.episode

    private fun spokenModel(track: TrackInfo, position: Long, lead: String?, appearance: Appearance = Appearance.DARK, kind: StageGrid.Kind = StageGrid.Kind.SINGLE, next: TrackInfo? = null) =
        Fixtures.spokenModel(track, position, lead, appearance, kind, next)

    private fun lead(pace: String?) = pace

    @Test fun audiobook() = shot("audiobook", spokenModel(book, 2_554_000L, lead(TimeText.speed(1.25f, Fixtures.texts))))

    @Test fun audiobookNumbered() = shot("audiobook_numbered", spokenModel(book, 4_100_000L, lead(StageTexts.sleep(Fixtures.at(23, 10), Fixtures.texts, Fixtures.zone))))

    @Test fun audiobookPaper() = shot("audiobook_paper", spokenModel(book, 2_554_000L, lead(TimeText.speed(1.5f, Fixtures.texts)), appearance = Appearance.LIGHT))

    @Test fun podcast() = shot("podcast", spokenModel(episode, 1_163_000L, lead(StageTexts.sleep(Fixtures.at(23, 10), Fixtures.texts, Fixtures.zone)), next = Catalog.nextEpisode))

    @Test fun podcastFlow() = captureRoboImage("build/screenshots/spoken/podcast_flow.png") {
        val scenes = Fixtures.flowScenes(listOf(Fixtures.track(SyntheticCover.MOSS), episode, Fixtures.track(SyntheticCover.TERRACOTTA)))
        Fixtures.Still { FlowStage(spokenModel(episode, 1_163_000L, lead(null), kind = StageGrid.Kind.FLOW), Fixtures.restingCards(scenes, 1)) }
    }

    private val transcript = Transcript.of(Catalog.episodeCues)
    private val skyTranscript = Transcript.of(Catalog.skyCues)
    private val aboutEpisode = Description.of(Catalog.EPISODE_NOTES)
    private val aboutBook = Description.of(Catalog.BOOK_BLURB)

    /** The whole screen [name] once it has come up, with [lyrics] or [about] beside [track] at [position] (ms). */
    private fun screen(
        name: String,
        track: TrackInfo,
        position: Long,
        lyrics: Lyrics? = null,
        about: About? = null,
        appearance: Appearance = Appearance.DARK,
        kind: StageGrid.Kind = StageGrid.Kind.SINGLE,
        display: DisplayOptions = DisplayOptions(),
        next: TrackInfo? = null,
        t: Texts = Fixtures.texts,
    ) {
        val stage = StageData(track, Fixtures.scene(track, appearance = appearance, kind = kind), lyrics, about = about)
        val flow = if (kind != StageGrid.Kind.FLOW) null else {
            val tracks = listOf(Fixtures.track(SyntheticCover.MOSS), track, Fixtures.track(SyntheticCover.TERRACOTTA))
            val scenes = Fixtures.flowScenes(tracks, appearance)
            FlowData(tracks.indices.map { FlowEntry(it.toLong(), tracks[it], scenes[it]) }, 1, lyrics, about)
        }
        val ui = UiState(
            screen = Screen.Stage(track, PlayerStatus.PLAYING, next),
            stage = stage.takeIf { flow == null },
            queue = if (flow == null) QueueDisplay.OFF else QueueDisplay.FLOW,
            flow = flow,
            appearance = appearance,
            display = display,
            chapter = ChapterPlace.at(track, position) { t.format(Strings.chapterNumber, it) },
            texts = t,
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Fixtures.Still { KlangbildRoot(ui, ScreenSpec.TV_1080, RootHooks(positionOf = { position }, now = { Fixtures.at(21, 47) }, glyphs = AndroidGlyphs)) }
        }
        compose.mainClock.advanceTimeBy(5_000)
        compose.onRoot().captureRoboImage("build/screenshots/spoken/$name.png")
    }

    @Test fun transcript() = screen("transcript", episode, 1_163_000L, lyrics = transcript)

    @Test fun transcriptPaper() = screen("transcript_paper_en", Catalog.skyEpisode, 1_160_000L, lyrics = skyTranscript, appearance = Appearance.LIGHT, t = en)

    @Test fun transcriptFlow() = screen("transcript_flow", episode, 1_163_000L, lyrics = transcript, kind = StageGrid.Kind.FLOW)

    @Test fun transcriptEdgeToEdge() = screen("transcript_edge", episode, 1_176_500L, lyrics = transcript, kind = StageGrid.Kind.EDGE)

    @Test fun aboutTheEpisode() = screen("about_episode", episode, 1_163_000L, about = aboutEpisode, next = Catalog.nextEpisode)

    @Test fun aboutTheEpisodePaper() = screen("about_episode_paper_en", Catalog.skyEpisode, 1_163_000L, about = Description.of(Catalog.SKY_NOTES), appearance = Appearance.LIGHT, t = en)

    @Test fun aboutTheEpisodeFlow() = screen("about_episode_flow", episode, 1_163_000L, about = aboutEpisode, kind = StageGrid.Kind.FLOW)

    @Test fun aboutTheBook() = screen("about_book", book, 2_554_000L, about = aboutBook)

    /** Without the bar, the footer names the book and its chapter. */
    @Test fun aboutTheBookWithoutBar() = screen("about_book_no_bar", book, 400_000L, about = aboutBook, display = DisplayOptions(progressBar = false))

    @Test fun aboutTheBookEdgeToEdge() = screen("about_book_edge", book, 2_554_000L, about = aboutBook, kind = StageGrid.Kind.EDGE)
}
