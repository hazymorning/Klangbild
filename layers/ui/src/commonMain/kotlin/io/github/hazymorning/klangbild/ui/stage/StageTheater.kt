package io.github.hazymorning.klangbild.ui.stage

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.hazymorning.klangbild.app.StageData
import io.github.hazymorning.klangbild.domain.PlayerStatus
import io.github.hazymorning.klangbild.domain.TrackInfo
import io.github.hazymorning.klangbild.render.ArtworkScene
import io.github.hazymorning.klangbild.ui.ChangingStatus
import io.github.hazymorning.klangbild.ui.ChangingWalls
import io.github.hazymorning.klangbild.ui.Motion
import io.github.hazymorning.klangbild.ui.RunChanges
import io.github.hazymorning.klangbild.ui.TextRise
import io.github.hazymorning.klangbild.ui.TheaterChanges
import io.github.hazymorning.klangbild.ui.rememberChangeFrame
import io.github.hazymorning.klangbild.ui.rememberTextMotion
import io.github.hazymorning.klangbild.ui.rememberWordsStates

/** How two consecutive stages differ, which decides the choreography. */
internal enum class Change {
    /** Another track with another cover: the new cover fades in over the old one. */
    FULL,

    /** The other view, whose cover and column stand in other places: the covers crossfade, and the new text follows. */
    VIEW,

    /** Another track with the same cover (the next track of an album): only the text changes. */
    TEXT,

    /** The same track with a new scene (a better cover) or new metadata: a crossfade. */
    SOFT,

    /** The same track on the other background (light ↔ dark): a slower crossfade, like the light outside. */
    WALL,

    /** The same track and cover with the column arranged anew (its words, those about it or the queue's list come or go): only the text changes. */
    COLUMN,

    /** The same track with another queue (an item put in, the order changed): only the list's rows move. */
    ROWS,
    ;

    /** A crossfade of the same track. */
    val isSoft get() = this == SOFT || this == WALL
}

/**
 * The stage with its transitions. On a track change the new cover comes up over the old one in a
 * plain crossfade (the screen never goes dark), while the background's light turns from the old
 * colors to the new. The old text leaves first, and the new lines rise into place one after
 * another. They do so too when the view changes and when the track's words, those about it or the
 * queue's list come or go. With the list, a new track moves it up: the rows that stay glide to
 * their new places, the first one goes as the new title comes, and a new row comes at the foot. A
 * pause dims the light, the cover and the text, and nothing moves.
 *
 * Every animated value is read inside draw or layer lambdas, so animations never recompose.
 *
 * @param modelFor builds the model for a stage (title, progress, status and so on).
 * @param intensity the light's strength from the settings (1 = as designed, 0 = off).
 */
@Composable
internal fun StageTheater(
    stage: StageData,
    status: PlayerStatus,
    modelFor: (StageData) -> StageModel,
    modifier: Modifier = Modifier,
    intensity: () -> Float = { 1f },
    /** The connection is lost: the stage dims like a pause. */
    linkDown: Boolean = false,
    /** The URL of the party playing here, while its code shows where the cover stands. */
    partyCode: String? = null,
) {
    val changes = remember { TheaterChanges(stage, Change.FULL) }
    RunChanges(changes, stage, trackKey = { it.track.key }) { old, target, newer ->
        val kind = changeOf(old, target)
        if (kind == null) {
            changes.current = target
            return@RunChanges false
        }
        changes.play(old, target, kind, durationOf(kind), riseOf(kind), newer)
        true
    }

    val cur = changes.current
    val prev = changes.previous
    val dim = rememberStageDim(status, linkDown, cur.scene.appearance)
    val kind = changes.kind
    val total = durationOf(kind)
    val frame = rememberChangeFrame(changes, total)

    val curModel = remember(cur, modelFor) { modelFor(cur) }
    val prevModel = remember(prev, modelFor) { prev?.let(modelFor) }
    val party = rememberPartyCode(partyCode, setOfNotNull(cur.scene.cardLook, prev?.scene?.cardLook), ::partyCard)
    // The slot's room of the stage shown and of the one leaving, kept per stage through a change.
    val queueRooms = remember { QueueRooms() }
    val curQueue = rememberQueuePlan(curModel, queueRooms)
    val prevQueue = prevModel?.let { rememberQueuePlan(it, queueRooms) }

    val lightLevel: () -> Float = { dim.lightLevel * intensity() }
    val coverChanges = prev != null && kind != Change.TEXT && kind != Change.COLUMN && kind != Change.ROWS
    // A new cover comes up over the old one, and the old one goes once it is covered (a station's
    // logo, clear around its mark, lets the old one fade with it there). When the view changes, the
    // old one goes as the new one comes, since the smaller one never covers the larger.
    val oldCover: () -> Float = {
        when (kind) {
            Change.FULL -> 1f - frame.p(Motion.ART_OUT_START_MS, Motion.ART_OUT_END_MS, Motion.Sine)
            Change.VIEW -> 1f - frame.p(Motion.VIEW_ART_OUT_START_MS, Motion.VIEW_ART_OUT_END_MS, Motion.Sine)
            else -> 1f
        }
    }
    val newCover: () -> Float = {
        when {
            !coverChanges -> 1f
            kind == Change.FULL -> frame.p(0, Motion.ART_IN_END_MS, Motion.Sine)
            kind == Change.VIEW -> frame.p(0, Motion.VIEW_ART_IN_END_MS, Motion.Sine)
            else -> frame.p(0, total, Motion.Sine)
        }
    }
    // The background's light turns from the old colors to the new over the whole change.
    val newWall: () -> Float = {
        when {
            !coverChanges -> 1f
            kind == Change.FULL || kind == Change.VIEW -> frame.p(0, Motion.GLOW_MS, Motion.Sine)
            else -> frame.p(0, total, Motion.Sine)
        }
    }
    // The text: the old block leaves first (from where it stood), and the new lines follow one
    // after another. A new look of the same track crossfades in place: the new lines stand at
    // once while the old ones go, but on the other background they come up with it (their inks
    // would otherwise stand at once, pale on the old background). The queue's list changing
    // beneath the same track leaves the text as it stands.
    val lines = rememberTextMotion(frame, changes.text, soft = kind.isSoft, fadeIn = prev != null && kind == Change.WALL)
    // The queue's rows are the queue, not the track: they come the whole way also when another
    // track hurries a change (the skipped track's own lines stay down), so every change finds
    // them whole and moves them on from there. They glide when the list goes on from the one
    // before (a new track moves it up, the queue changed) in the same view, else they come and go
    // with the text, as its last line.
    val rowsIn: () -> Float = {
        when {
            frame.stale -> 1f
            kind == Change.WALL -> frame.p(0, total, Motion.Sine)
            else -> changes.text.unheld(TextLine.FOOTER)
        }
    }
    val rowsInRise: () -> Float = { if (frame.stale) 0f else Motion.RISE_DP * (1f - changes.text.unheld(TextLine.FOOTER)) }
    // The queue changed beneath the track (with a new look of it too): only the rows move.
    val reordered = kind == Change.ROWS ||
        (kind == Change.SOFT && prevQueue != null && curQueue != null && prevQueue.rows.map { it.id } != curQueue.rows.map { it.id })
    val rowsGlide = prevQueue != null && curQueue != null && (kind == Change.FULL || kind == Change.TEXT || reordered) &&
        prevQueue.rows.any { a -> curQueue.rows.any { it.id == a.id } }
    val rows = when {
        prev == null -> RowsMotion.Still
        // Rows that go dissolve first, the others move, and rows put in come once their place is clear.
        reordered -> RowsMotion(
            matched = rowsGlide,
            glide = { frame.p(ROWS_CLEAR_MS, ROWS_SETTLED_MS) },
            oldAlpha = { 1f - frame.p(0, ROWS_CLEAR_MS) },
            oldRise = { 0f },
            newAlpha = { frame.p(if (rowsGlide) ROWS_COME_MS else ROWS_CLEAR_MS, total) },
            newRise = { 0f },
            // A row cover made meanwhile comes in over the whole change, where its row stands.
            lateCoverAlpha = { frame.p(0, total, Motion.Sine) },
        )
        // Rows in both lists glide to their places once the old text has left. On another
        // background the old row covers stay whole under the new ones, as the cover does, where
        // the same rows stand.
        else -> {
            val sameRows = kind == Change.WALL && prevQueue?.rows?.map { it.id } == curQueue?.rows?.map { it.id }
            RowsMotion(
                matched = rowsGlide,
                glide = { frame.p(Motion.TEXT_OUT_MS, Motion.TEXT_OUT_MS + ROWS_GLIDE_MS) },
                oldAlpha = lines.out,
                oldRise = lines.outRise,
                newAlpha = rowsIn,
                newRise = rowsInRise,
                oldCoverAlpha = if (sameRows) ({ 1f }) else lines.out,
            )
        }
    }

    val wordsStates = rememberWordsStates(cur, prev)
    SideEffect { queueRooms.keep(setOfNotNull(cur.scene.key, prev?.scene?.key)) }

    Box(modifier.fillMaxSize()) {
        ChangingWalls(cur.scene, old = prev?.scene?.takeIf { coverChanges }, alpha = newWall, lightLevel = lightLevel)
        // A party's code stands in the cover's place and stays while the tracks change beneath it.
        // Once it has come up, no cover is drawn, or it would shine through as the card changes.
        val covers: () -> Float = { if (party.shown() < 1f) 1f else 0f }
        if (prev != null && coverChanges) CoverLayer(prev.scene, alpha = { covers() * oldCover() }, coverLevel = { dim.coverLevel })
        CoverLayer(cur.scene, alpha = { covers() * newCover() }, coverLevel = { dim.coverLevel })
        // When the background or the view changes, the card changes as the cover would.
        val cardChanges = prev != null && prev.scene.cardLook != cur.scene.cardLook
        if (cardChanges) PartyCodeLayer(party.on(prev.scene), prev.scene, alpha = { party.shown() * oldCover() }, coverLevel = { dim.coverLevel })
        PartyCodeLayer(party.on(cur.scene), cur.scene, alpha = { party.shown() * if (cardChanges) newCover() else 1f }, coverLevel = { dim.coverLevel })
        CompositionLocalProvider(LocalWordsStates provides wordsStates) {
            // While only the queue's rows move, the text stays as it stands: nothing leaves.
            if (prevModel != null && kind != Change.ROWS) {
                // Composed anew for each change, or the text would start with the last line of the one that left before.
                key(changes.began) {
                    TextLayer(prevModel, alpha = lines.oldAlpha, rise = lines.oldRise, textLevel = { dim.textLevel }, queuePlan = prevQueue)
                }
            }
            TextLayer(curModel, alpha = lines.newAlpha, rise = lines.newRise, textLevel = { dim.textLevel }, queuePlan = curQueue)
        }
        QueueRowsLayer(curQueue, prevQueue, rows, textLevel = { dim.textLevel }, coverLevel = { dim.coverLevel })
        ChangingStatus(curModel, old = prevModel?.takeIf { kind == Change.WALL || kind == Change.VIEW }, frame)
    }
}

/**
 * How [new] differs from [old], the stage on screen. Null when only what the stage doesn't draw
 * has changed (another artwork URL for the same cover), so there is nothing to watch.
 */
internal fun changeOf(old: StageData, new: StageData): Change? {
    if (new.scene === old.scene && new.lyrics === old.lyrics && new.about == old.about && new.queue == old.queue && drawnAlike(new.track, old.track)) return null
    if (new.scene.layout != old.scene.layout) return Change.VIEW
    if (new.track.key != old.track.key) {
        // Only the text changes for the next track of the same cover, unless the background changes with it.
        return if (sameCover(old.scene, new.scene) && new.scene.appearance == old.scene.appearance) Change.TEXT else Change.FULL
    }
    return when {
        new.scene.appearance != old.scene.appearance -> Change.WALL
        new.scene !== old.scene -> Change.SOFT
        new.lyrics !== old.lyrics || new.about != old.about || (new.queue == null) != (old.queue == null) -> Change.COLUMN
        new.queue != old.queue && drawnAlike(new.track, old.track) -> Change.ROWS
        else -> Change.SOFT
    }
}

private fun durationOf(change: Change) = when (change) {
    Change.FULL -> Motion.TRACK_CHANGE_MS
    Change.VIEW -> Motion.VIEW_CHANGE_MS
    Change.TEXT, Change.COLUMN -> Motion.TEXT_CHANGE_MS
    Change.SOFT -> Motion.SOFT_SWAP_MS
    Change.WALL -> Motion.WALL_CHANGE_MS
    Change.ROWS -> Motion.QUEUE_CHANGE_MS
}

/** How the new text of a change rises, or null when the text stays. */
private fun riseOf(change: Change): TextRise? = when (change) {
    Change.FULL -> TextRise(Motion.TEXT_IN_MS, durationOf(change))
    Change.VIEW -> TextRise(Motion.VIEW_TEXT_IN_MS, durationOf(change))
    Change.TEXT, Change.COLUMN -> TextRise(Motion.TEXT_IN_SAME_COVER_MS, durationOf(change))
    else -> null
}

/** How long the rows take to glide to their new places, once the old text has left (ms). */
private const val ROWS_GLIDE_MS = 600

/** When the queue changes beneath a track, the rows that go have gone after this long (ms). */
private const val ROWS_CLEAR_MS = 300

/** The rows that stay move until this time in such a change (ms). */
private const val ROWS_SETTLED_MS = 750

/** The rows put in come from this time on, when their place is nearly clear (ms). */
private const val ROWS_COME_MS = 650

/**
 * Whether the stage draws [a] and [b] alike: the cover comes with the scene, so another artwork
 * URL, or what only the quick settings and the queue read, changes nothing on screen.
 */
internal fun drawnAlike(a: TrackInfo, b: TrackInfo): Boolean =
    a == b.copy(artworkUrl = a.artworkUrl, artworkFallbackUrl = a.artworkFallbackUrl, favorite = a.favorite, songPicture = a.songPicture, queueItemId = a.queueItemId)

/** Whether [a] and [b] show the same cover (same shape and thumbnail), as consecutive tracks of one album do. */
internal fun sameCover(a: ArtworkScene, b: ArtworkScene): Boolean =
    a.shape == b.shape && a.coverGenerated == b.coverGenerated && a.thumb.contentEquals(b.thumb)
