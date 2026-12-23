package io.github.hazymorning.klangbild.data.ma

import io.github.hazymorning.klangbild.domain.Lrc
import io.github.hazymorning.klangbild.domain.Lyrics
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.domain.Transcript
import io.github.hazymorning.klangbild.json.string
import io.github.hazymorning.klangbild.math.RecentMap
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.io.IOException
import kotlin.time.Clock

/**
 * The words of what plays and of what is up next, from Music Assistant: a song's lyrics or a
 * podcast episode's transcript. A queue item that brings its words along, or says that there are
 * none, is known at once. For any other Music Assistant is asked ([MaClient.lyrics],
 * [MaClient.transcript]), one item at a time: the one that plays first, then the one up next, so
 * that its words are there when it starts. That call may take a while (Music Assistant looks
 * lyrics up online at most once in 30 seconds) and holds nothing else up. What is known is kept
 * by the item's URI, a transcript, which is long, only while it is wanted. A call for an item that
 * neither plays nor comes next any more is canceled, and its answer, should it come all the same,
 * is dropped. On a version without the call, an item that brings no words has none.
 */
class MaLyrics(
    private val client: MaClient,
    scope: CoroutineScope,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** Something new is known about an item that plays or comes next. */
    changed: () -> Unit,
) {
    /**
     * What is known of an item's words: synced [lyrics], or null when it has none or the call
     * failed ([failedAt]), perhaps because Music Assistant is [tooOld] to have transcripts.
     */
    class Known(val lyrics: Lyrics?, val tooOld: Boolean = false, internal val failedAt: Long? = null)

    private val known = RecentMap<String, Known>(KEEP)
    private val lock = SynchronizedObject()

    /** The episodes whose transcripts are kept: those wanted last. */
    private var episodes: Set<String> = emptySet()

    private val calls = OneAtATime(scope, lock, QueueItem::uri, ::ask, ::keep, changed)

    /** What is known of the words of the item at [uri]; null while nothing is. */
    fun known(uri: String): Known? = synchronized(lock) { known[uri] }

    /** The items whose words are wanted now: the one that plays, then the one up next. */
    fun want(items: List<QueueItem>): Unit = synchronized(lock) {
        val t = now()
        val wanted = items.filter { it.kind == MediaKind.PODCAST }.mapTo(HashSet()) { it.uri }
        for (uri in episodes - wanted) known.remove(uri)
        episodes = wanted
        for (item in items) {
            // A failed call is tried again after a while, should the item come again.
            val failedAt = known[item.uri]?.failedAt
            if (failedAt != null && t - failedAt >= RETRY_MS) known.remove(item.uri)
            if (item.uri !in known) told(item)?.let { known[item.uri] = it }
        }
        calls.want(items.filter { it.uri !in known })
    }

    /** Stops asking (the connection ends). */
    fun stop(): Unit = calls.stop()

    /** What [item] itself tells of its words; null when Music Assistant has to be asked. */
    private fun told(item: QueueItem): Known? = when (item.kind) {
        MediaKind.MUSIC -> if (item.lyrics == null && item.lrcLyrics == null) null else Known(Lrc.of(item.lyrics, item.lrcLyrics))
        MediaKind.PODCAST -> if (item.hasTranscript == false) Known(null) else null
        else -> Known(null)
    }

    /** The words Music Assistant has for [item], none for a while when the call fails, as it does on a version without it. */
    private suspend fun ask(item: QueueItem): Known = try {
        Known(if (item.kind == MediaKind.PODCAST) transcript(item) else client.lyrics(item.media).let { (plain, lrc) -> Lrc.of(plain, lrc) })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Known(null, tooOld = e is MaUnknownCommandException && item.kind == MediaKind.PODCAST, failedAt = now())
    }

    /** The transcript of [episode]; fails when Music Assistant says there is one but couldn't get it. */
    private suspend fun transcript(episode: QueueItem): Lyrics? {
        val id = episode.media.string("item_id") ?: return null
        val provider = episode.media.string("provider") ?: return null
        val cues = client.transcript(id, provider)
        if (cues == null && episode.hasTranscript == true) throw IOException("Music Assistant could not get the transcript")
        return cues?.let(Transcript::of)
    }

    /** Keeps the answer about [item]; every answer is news. */
    private fun keep(item: QueueItem, answer: Known): Boolean {
        known[item.uri] = answer
        return true
    }

    companion object {
        /** The items whose words are kept: far more than plays in an evening's queue around the one on stage. */
        const val KEEP = 64

        /** A call that failed is made again after this long, should its item come again. */
        const val RETRY_MS = 10 * 60_000L
    }
}
