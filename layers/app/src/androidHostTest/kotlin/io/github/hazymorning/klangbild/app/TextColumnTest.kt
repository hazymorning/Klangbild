package io.github.hazymorning.klangbild.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import io.github.hazymorning.klangbild.color.Appearance
import io.github.hazymorning.klangbild.config.QueueDisplay
import io.github.hazymorning.klangbild.config.Settings
import io.github.hazymorning.klangbild.data.AndroidPictureDecoder
import io.github.hazymorning.klangbild.data.ArtworkLoader
import io.github.hazymorning.klangbild.data.httpClient
import io.github.hazymorning.klangbild.domain.ArtistBio
import io.github.hazymorning.klangbild.domain.Description
import io.github.hazymorning.klangbild.domain.KnownAbout
import io.github.hazymorning.klangbild.domain.KnownLyrics
import io.github.hazymorning.klangbild.domain.LinkState
import io.github.hazymorning.klangbild.domain.Lrc
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.domain.PlayerSnapshot
import io.github.hazymorning.klangbild.domain.PlayerStatus
import io.github.hazymorning.klangbild.domain.Screen
import io.github.hazymorning.klangbild.domain.SourceState
import io.github.hazymorning.klangbild.domain.TrackInfo
import io.github.hazymorning.klangbild.render.ScreenSpec
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test

/**
 * What takes the text column as chosen: a track's words, else a few sentences about it, else the
 * queue's list.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class TextColumnTest {
    /** No picture comes: the generated cover stands in at once. */
    private val http = httpClient(OkHttp.create { addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(404).message("Not found").body("".toResponseBody()).build()
    } })

    private val song = TrackInfo("Eins", listOf("Lumen Drive"), album = "Album", durationMs = 200_000, artworkUrl = "http://192.168.1.5:8095/one.jpg")
    private val next = TrackInfo("Zwei", listOf("Theo Lind"), album = "Other", durationMs = 180_000, artworkUrl = "http://192.168.1.5:8095/two.jpg")
    private val about = ArtistBio.of("Lumen Drive is a German synthwave duo. It was formed in 2016.")!!
    private val source = SourceState(
        link = LinkState.CONNECTED,
        player = PlayerSnapshot(PlayerStatus.PLAYING, song),
        next = next,
        queueKnown = true,
        coming = listOf(next),
        about = KnownAbout(song.key, about),
    )

    /** The stage for what plays in [source] as the builder makes it with [settings]. */
    private fun stage(settings: Settings, source: SourceState = this.source): StageData = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val builder = StageBuilder(scope, ArtworkLoader(http, http, { null }, AndroidPictureDecoder), QuietLog, System::currentTimeMillis) {}
            builder.screen(ScreenSpec(960, 540, 1f))
            val stage = Screen.Stage(source.player!!.track!!, PlayerStatus.PLAYING, next = next)
            builder.follow(settings, source, stage, onStage = null)
            var ui = UiState(screen = stage, queue = settings.queue, source = source)
            withTimeout(30_000) {
                while (ui.stage == null) {
                    ui = builder.build(ui, settings, stage, Look(Appearance.DARK, 1f), null)
                    delay(20)
                }
            }
            ui.stage!!
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `with Artist info on, the sentences take the column, also from the queue's list`() {
        val on = stage(Settings(artistInfo = true, queue = QueueDisplay.LIST))
        assertThat(on.about).isSameInstanceAs(about)
        assertThat(on.queue).isNull()
        val off = stage(Settings(queue = QueueDisplay.LIST))
        assertThat(off.about).isNull()
        assertThat(off.queue).isNotNull()
    }

    @Test
    fun `the song's words come first, and another song's artist is not this one's`() {
        val words = Lrc.parse("[00:05.00]Erste Zeile\n[00:09.00]Zweite Zeile")!!
        val both = stage(Settings(artistInfo = true, lyrics = true), source.copy(lyrics = KnownLyrics(song.key, words)))
        assertThat(both.lyrics).isSameInstanceAs(words)
        assertThat(both.about).isNull()
        // Lyrics on, but this song has none: the artist's sentences.
        assertThat(stage(Settings(artistInfo = true, lyrics = true), source.copy(lyrics = KnownLyrics(song.key, null))).about).isSameInstanceAs(about)
        assertThat(stage(Settings(artistInfo = true), source.copy(about = KnownAbout(next.key, about))).about).isNull()
    }

    private val episode = TrackInfo("Folge 12", listOf("Nachtgespräche"), durationMs = 2_400_000, kind = MediaKind.PODCAST)
    private val said = Description.of("<p>Zwei Freunde gehen eine Nacht lang durch Essen und reden über das, was bleibt, wenn die Zechen schließen.</p>")!!
    private val spoken = Lrc.parse("[00:02.00]Guten Abend zusammen.\n[00:06.00]Heute gehen wir durch die Nacht.")!!

    /** [track] plays, with what is [said] about it. */
    private fun playing(track: TrackInfo) = source.copy(player = PlayerSnapshot(PlayerStatus.PLAYING, track), about = KnownAbout(track.key, said))

    @Test
    fun `an episode's transcript comes first, then what is said about it, each as chosen`() {
        val both = Settings(transcript = true, spokenInfo = true)
        val plays = playing(episode)
        val read = stage(both, plays.copy(lyrics = KnownLyrics(episode.key, spoken)))
        assertThat(read.lyrics).isSameInstanceAs(spoken)
        assertThat(read.about).isNull()
        // Not known yet whether it has a transcript: neither, so nothing has to give way.
        assertThat(stage(both, plays).about).isNull()
        assertThat(stage(both, plays.copy(lyrics = KnownLyrics(episode.key, null))).about).isSameInstanceAs(said)
        assertThat(stage(Settings(spokenInfo = true), plays).about).isSameInstanceAs(said)
        // A song's settings say nothing about an episode.
        val music = stage(Settings(lyrics = true, artistInfo = true), plays.copy(lyrics = KnownLyrics(episode.key, spoken)))
        assertThat(music.lyrics).isNull()
        assertThat(music.about).isNull()
    }

    @Test
    fun `what is said about a book takes the column with the setting for books and podcasts`() {
        val book = TrackInfo("Das leere Haus", listOf("Carla Weiss"), durationMs = 36_000_000, kind = MediaKind.AUDIOBOOK)
        assertThat(stage(Settings(spokenInfo = true, transcript = true), playing(book)).about).isSameInstanceAs(said)
        assertThat(stage(Settings(artistInfo = true), playing(book)).about).isNull()
    }
}
