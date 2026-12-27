package io.github.hazymorning.klangbild.ui.stage

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import io.github.hazymorning.klangbild.color.Appearance
import io.github.hazymorning.klangbild.render.ArtworkScene
import io.github.hazymorning.klangbild.render.QrCode
import io.github.hazymorning.klangbild.ui.LocalStill
import io.github.hazymorning.klangbild.ui.Motion
import io.github.hazymorning.klangbild.ui.QrCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** What a party's card is drawn for: its side, which is the cover's (px), and the background it stands on. */
internal data class CardLook(val sizePx: Int, val wall: Appearance)

/** How a party's card looks in the place of this scene's cover. */
internal val ArtworkScene.cardLook: CardLook get() = CardLook(cover.width, appearance)

/**
 * A party's code as the stage shows it: its cards, one for each look on stage, and how far it has
 * come up ([shown], 0 to 1).
 */
internal class PartyCode<T : Any>(private val cards: Map<CardLook, T>, val shown: () -> Float) {
    /** The card in the place of [scene]'s cover, or the other background's until that one is made. */
    fun on(scene: ArtworkScene): T? = scene.cardLook.let { look ->
        cards[look] ?: cards.entries.firstOrNull { it.key.sizePx == look.sizePx }?.value
    }
}

/**
 * The code of the party playing here ([url], null: none shows). [make] draws its card off the
 * main thread for each of the [looks] on stage: a change to the other background or the other
 * view has the code on both sides. It comes up once its card is there and goes in a quiet
 * crossfade. Until the card of a new URL is made, the last one stays.
 */
@Composable
internal fun <T : Any> rememberPartyCode(url: String?, looks: Set<CardLook>, make: (String, CardLook) -> T?): PartyCode<T> {
    if (LocalStill.current) {
        // A still has the code at once.
        val cards = remember(url, looks) {
            if (url == null) emptyMap() else looks.mapNotNull { l -> make(url, l)?.let { l to it } }.toMap()
        }
        return PartyCode(cards) { if (cards.isEmpty()) 0f else 1f }
    }
    var made by remember { mutableStateOf(emptyMap<CardLook, Pair<String, T>>()) }
    LaunchedEffect(url, looks) {
        if (url == null) {
            // Let go once it has faded out, with a little time to spare.
            delay(Motion.SOFT_SWAP_MS + 200L)
            made = emptyMap()
            return@LaunchedEffect
        }
        for (look in looks) {
            if (made[look]?.first == url) continue
            val card = withContext(Dispatchers.Default) { make(url, look) } ?: continue
            made = made + (look to (url to card))
        }
        made = made.filterKeys { it in looks }
    }
    val cards = made.mapValues { it.value.second }
    val shown by animateFloatAsState(
        if (url != null && cards.isNotEmpty()) 1f else 0f,
        tween(Motion.SOFT_SWAP_MS, easing = Motion.Dimmer),
        label = "party-code",
    )
    return PartyCode(cards) { shown }
}

/**
 * The QR code of [url] as a card with [look], like the setup's: dark modules on whole pixels on
 * ivory (whiter on the light background). Null for a URL no QR code can hold.
 */
internal fun partyCard(url: String, look: CardLook): ImageBitmap? {
    val matrix = try {
        QrCode.matrix(url)
    } catch (_: IllegalArgumentException) {
        return null
    }
    return QrCard.of(matrix, look.sizePx, look.wall)
}

/**
 * The party's code ([card]) where the cover of [scene] stands, so guests can scan it from the
 * couch to add tracks: drawn 1:1 on whole pixels with the cover's corners and filter, and dimmed
 * with it ([coverLevel]). The track's lines stay beside it, and the background's light and the
 * lights' colors stay the track's.
 */
@Composable
internal fun PartyCodeLayer(card: ImageBitmap?, scene: ArtworkScene, alpha: () -> Float, coverLevel: () -> Float) {
    if (card == null) return
    val brush = remember(card) { ShaderBrush(ImageShader(card, TileMode.Clamp, TileMode.Clamp)) }
    val filters = remember { CoverFilters() }
    val rect = scene.layout.artRect
    Canvas(Modifier.fillMaxSize()) {
        // The fade goes with the draw call: no layer of the screen's size.
        val a = alpha().coerceIn(0f, 1f)
        if (a <= 0f) return@Canvas
        val filter = filters.at(coverLevel(), scene.appearance)
        val corner = CornerRadius(scene.corner * density)
        // The card's pixels start at its corner, which stands on a whole pixel.
        translate((rect.left * density).roundToInt().toFloat(), (rect.top * density).roundToInt().toFloat()) {
            drawRoundRect(brush, Offset.Zero, Size(card.width.toFloat(), card.height.toFloat()), corner, alpha = a, colorFilter = filter)
        }
    }
}
