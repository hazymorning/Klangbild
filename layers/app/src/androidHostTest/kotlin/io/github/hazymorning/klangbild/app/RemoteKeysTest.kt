package io.github.hazymorning.klangbild.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.github.hazymorning.klangbild.config.QueueDisplay
import io.github.hazymorning.klangbild.data.httpClient
import io.github.hazymorning.klangbild.render.ScreenSpec
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test

/** The remote's keys as Android hands them over: a held key goes down again about twenty times a second, then is let go once. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RemoteKeysTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = httpClient(OkHttp.create())

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    /** The keys of a controller that has read its settings and is connecting to Home Assistant. */
    private fun keys(): Pair<NowPlayingController, RemoteKeys> = runBlocking {
        val values = MemoryValues(mapOf("ha_url" to "http://127.0.0.1:9", "ha_token" to "t", "entity_id" to "media_player.wz", "queue" to "LIST"))
        val controller = testController(scope, http, values)
        controller.attach(ScreenSpec(960, 540, 1f))
        withTimeout(5_000) { controller.ui.first { it.queue == QueueDisplay.LIST } }
        controller to RemoteKeys(controller)
    }

    /** [key] pressed and held for three repeats. */
    private fun RemoteKeys.hold(key: RemoteKey) {
        for (repeat in 0..3) down(key, repeat)
    }

    private fun RemoteKeys.letGo(key: RemoteKey) = up(key, followed = false, canceled = false)

    @Test
    fun `down held opens the quick settings and leaves them open`() {
        val (controller, keys) = keys()
        keys.hold(RemoteKey.DOWN)
        keys.letGo(RemoteKey.DOWN)
        assertThat(controller.quick.isOpen).isTrue()
    }

    @Test
    fun `up held opens the settings, and the explanation shows while it is held`() {
        val (controller, keys) = keys()
        keys.hold(RemoteKey.UP)
        assertThat(controller.ui.value.menu?.held).isEqualTo(false)
        keys.letGo(RemoteKey.UP)
        assertThat(controller.menu.isOpen).isTrue()
    }

    @Test
    fun `Menu held opens the settings or closes them, once`() {
        val (controller, keys) = keys()
        keys.hold(RemoteKey.MENU)
        keys.letGo(RemoteKey.MENU)
        assertThat(controller.menu.isOpen).isTrue()
        keys.hold(RemoteKey.MENU)
        keys.letGo(RemoteKey.MENU)
        assertThat(controller.menu.isOpen).isFalse()
    }
}
