package io.github.hazymorning.klangbild.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isNull
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.hazymorning.klangbild.art.SyntheticCover
import io.github.hazymorning.klangbild.color.Appearance
import io.github.hazymorning.klangbild.domain.PlayerStatus
import io.github.hazymorning.klangbild.render.StageGrid
import io.github.hazymorning.klangbild.ui.stage.PartyCode
import io.github.hazymorning.klangbild.ui.stage.cardLook
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test

/**
 * A party's code where the cover stands, for the guests to scan from the couch. Read from
 * rendered pixels, it gives the party's link back beside a single cover and in Cover Flow, on
 * both walls, on the cover's colors and in a pause, and nothing of the cover shows through it.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class PartyCodeTest {
    @get:Rule
    val compose = composeRule()

    private var shown by mutableStateOf<(@Composable () -> Unit)?>(null)

    /** Renders [content] as a still, kept as `party/[name].png`. */
    private fun render(name: String, content: @Composable () -> Unit): Pixels {
        if (shown == null) compose.setContent { shown?.let { Fixtures.Still(it) } }
        shown = content
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screenshots/party/$name.png")
        return compose.pixels()
    }

    /** What a phone's camera reads in the code within [box] (px: x0, y0, x1, y1). */
    private fun scan(px: Pixels, box: IntArray): String {
        val w = box[2] - box[0]
        val h = box[3] - box[1]
        val pixels = IntArray(w * h) { px[box[0] + it % w, box[1] + it / w] }
        val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, pixels)))
        return QRCodeReader().decode(image, mapOf(DecodeHintType.TRY_HARDER to true)).text
    }

    /** The largest difference (levels, any channel) between the pixels in [box] and its first one. */
    private fun spread(px: Pixels, box: IntArray): Int {
        val first = px[box[0], box[1]]
        var worst = 0
        for (y in box[1] until box[3]) for (x in box[0] until box[2]) worst = maxOf(worst, Pixels.apart(px[x, y], first))
        return worst
    }

    private val song = Fixtures.track(SyntheticCover.BAUHAUS)

    /** The single cover's artwork at 2 px a dp (380 dp with 80 dp above, below and to its left), inside its corners. */
    private val single = intArrayOf(160 + 16, 160 + 16, 920 - 16, 920 - 16)

    /** Cover Flow's middle card (312 dp, its middle 317 dp from the left and in the middle of the height), inside its corners. */
    private val middle = intArrayOf(322 + 14, 228 + 14, 946 - 14, 852 - 14)

    @Test
    fun `where the cover stands, the code gives the party's link`() {
        for (wall in Appearance.entries) for (colors in listOf(false, true)) {
            val name = "single_${wall.name.lowercase()}" + if (colors) "_colors" else ""
            val px = render(name) {
                Fixtures.Theater(
                    Fixtures.stage(song, appearance = wall, coverField = colors),
                    PlayerStatus.PLAYING,
                    next = Fixtures.spiegel,
                    group = "Wohnzimmer",
                    partyCode = LINK,
                )
            }
            assertThat(scan(px, single), name = name).isEqualTo(LINK)
            // Above the code its card is plain: nothing of the cover shows through.
            assertThat(spread(px, intArrayOf(single[0], single[1], single[2], single[1] + 40)), name = "$name: above the code").isLessThanOrEqualTo(2)
        }
    }

    @Test
    fun `in a pause the code dims with the cover and still reads`() {
        val px = render("single_paused") {
            Fixtures.Theater(Fixtures.stage(song), PlayerStatus.PAUSED, next = Fixtures.spiegel, group = "Wohnzimmer", partyCode = LINK)
        }
        assertThat(scan(px, single)).isEqualTo(LINK)
    }

    @Test
    fun `in Cover Flow the code stands in the middle card's place`() {
        val strip = listOf(SyntheticCover.TERRACOTTA, SyntheticCover.MOSS, SyntheticCover.BAUHAUS, SyntheticCover.WHITE_SPACE, SyntheticCover.NIGHT_DRIVE)
        for (wall in Appearance.entries) {
            val scenes = strip.mapIndexed { i, c -> i.toLong() to Fixtures.scene(Fixtures.track(c), appearance = wall, kind = StageGrid.Kind.FLOW) }.toMap()
            val name = "flow_${wall.name.lowercase()}"
            val px = render(name) { Fixtures.FlowTheaterOf(Fixtures.flow(scenes, listOf(0, 1, 2, 3, 4), 2), partyCode = LINK) }
            assertThat(scan(px, middle), name = name).isEqualTo(LINK)
            assertThat(spread(px, intArrayOf(middle[0], middle[1], middle[2], middle[1] + 30)), name = "$name: above the code").isLessThanOrEqualTo(2)
        }
    }

    @Test
    fun `until its card is made, the other background's stands in, but none of another size`() {
        val dark = Fixtures.scene(song)
        val party = PartyCode(mapOf(dark.cardLook to "dark")) { 1f }
        assertThat(party.on(dark)).isEqualTo("dark")
        assertThat(party.on(Fixtures.scene(song, appearance = Appearance.LIGHT))).isEqualTo("dark")
        assertThat(party.on(Fixtures.scene(song, kind = StageGrid.Kind.EDGE))).isNull()
    }

    private companion object {
        /** A party's link as Music Assistant hands it out with remote access (the longer kind). */
        const val LINK = "https://app.music-assistant.io/?remote_id=K7QF2M9XW3&join=Q4WZ8TNP"
    }
}
