package io.github.hazymorning.klangbild.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import io.github.hazymorning.klangbild.color.Appearance
import io.github.hazymorning.klangbild.config.QueueDisplay
import io.github.hazymorning.klangbild.config.Settings
import io.github.hazymorning.klangbild.config.StageView
import io.github.hazymorning.klangbild.data.AndroidPictureDecoder
import io.github.hazymorning.klangbild.data.ArtworkLoader
import io.github.hazymorning.klangbild.data.httpClient
import io.github.hazymorning.klangbild.domain.LinkState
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test

/** Cover Flow comes as a whole: no card joins the strip after it shows, which would move it again. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class WholeStripTest {
    private val before = TrackInfo("Eins", listOf("A"), album = "Vorher", artworkUrl = "http://192.168.1.5:8095/before.jpg")
    private val playing = TrackInfo("Zwei", listOf("B"), album = "Jetzt", artworkUrl = "http://192.168.1.5:8095/playing.jpg")
    private val after = TrackInfo("Drei", listOf("C"), album = "Danach", artworkUrl = "http://192.168.1.5:8095/after.jpg")

    /** Holds back the picture of the album before. */
    private val gate = CountDownLatch(1)

    /** Every picture is missing, so the generated covers stand in. */
    private val http = httpClient(OkHttp.create { addInterceptor { chain ->
        if (chain.request().url.toString() == before.artworkUrl) gate.await()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(404).message("Not found").body("".toResponseBody()).build()
    } })

    @Test
    fun `Cover Flow shows once every card is ready`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val made = AtomicInteger()
            val builder = StageBuilder(scope, ArtworkLoader(http, http, { null }, AndroidPictureDecoder), QuietLog, System::currentTimeMillis) { made.incrementAndGet() }
            builder.screen(ScreenSpec(960, 540, 1f))
            val settings = Settings(view = StageView.FLOW)
            val source = SourceState(
                link = LinkState.CONNECTED,
                player = PlayerSnapshot(PlayerStatus.PLAYING, playing),
                next = after,
                queueKnown = true,
                coming = listOf(after),
                played = listOf(before),
            )
            val stage = Screen.Stage(playing, PlayerStatus.PLAYING, next = after)
            val look = Look(Appearance.DARK, 1f)
            val cards = listOf(before, playing, after)
            assertThat(builder.follow(settings, source, stage, onStage = null)).isTrue()
            var ui = UiState(screen = stage, queue = QueueDisplay.FLOW, source = source)
            // Whenever the strip shows, it shows with every card.
            fun build() {
                ui = builder.build(ui, settings, stage, look, null)
                ui.flow?.let { flow -> assertThat(flow.cards.map { it.track }).isEqualTo(cards) }
            }
            // The middle card and the one after it are made while the one before is held back.
            withTimeout(30_000) {
                while (made.get() < 2) {
                    build()
                    delay(20)
                }
            }
            build()
            gate.countDown()
            withTimeout(30_000) {
                while (ui.flow == null) {
                    build()
                    delay(20)
                }
            }
        } finally {
            gate.countDown()
            scope.cancel()
        }
    }
}
