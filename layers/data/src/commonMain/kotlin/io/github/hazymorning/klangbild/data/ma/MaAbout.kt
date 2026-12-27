package io.github.hazymorning.klangbild.data.ma

import io.github.hazymorning.klangbild.domain.About
import io.github.hazymorning.klangbild.domain.ArtistBio
import io.github.hazymorning.klangbild.domain.Description
import io.github.hazymorning.klangbild.domain.MediaKind
import io.github.hazymorning.klangbild.json.string
import io.github.hazymorning.klangbild.math.RecentMap
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

/**
 * What the few sentences beside the cover are about, as Music Assistant names it in its queue: a
 * song's first artist, or the podcast episode or the book itself. [description] is what the
 * queue already says about it.
 */
data class Subject(val type: String, val itemId: String, val provider: String, val description: String?) {
    /** The same artist, episode or book across the queue. */
    val key: String get() = "$provider/$type/$itemId"

    companion object {
        const val ARTIST = "artist"

        /** The subject of [item], or null when it names none. */
        fun of(item: QueueItem): Subject? {
            val song = item.kind == MediaKind.MUSIC
            val about = (if (song) (item.media["artists"] as? JsonArray)?.firstOrNull() else item.media) as? JsonObject ?: return null
            return Subject(
                type = if (song) ARTIST else about.string("media_type") ?: return null,
                itemId = about.string("item_id")?.takeIf { it.isNotBlank() } ?: return null,
                provider = about.string("provider")?.takeIf { it.isNotBlank() } ?: return null,
                description = descriptionOf(about),
            )
        }
    }
}

/** What Music Assistant's [item] says about itself (`metadata.description`), often in HTML. */
private fun descriptionOf(item: JsonObject?): String? =
    (item?.get("metadata") as? JsonObject)?.string("description")?.takeIf { it.isNotBlank() }

/**
 * What Music Assistant can tell about what plays and about what is up next: about a song's first
 * artist the opening of their Wikipedia article, which its Wikipedia provider writes in Music
 * Assistant's language, and about a podcast episode or a book what its publisher says. An episode
 * mostly brings that along in the queue, but a book started from a list doesn't. What is missing
 * is asked for ([MaClient.item]), one subject at a time, what plays first, and what is known is
 * kept by the subject. Reading an artist from the library also has Music Assistant look for a text
 * it still lacks, so an artist without one is asked about again a while later, a few times. An
 * artist Music Assistant only has from a streaming service brings what that service says, often
 * nothing.
 */
class MaAbout(
    private val client: MaClient,
    scope: CoroutineScope,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** Something new is known about what plays or comes next. */
    changed: () -> Unit,
) {
    /**
     * What is known about a subject: a few sentences ([about]), or null for none. Asked [asks]
     * times, the last at [askedAt]; a call that [failed] is made again much later.
     */
    class Known(val about: About?, internal val askedAt: Long, internal val asks: Int, internal val failed: Boolean = false)

    private val known = RecentMap<String, Known>(KEEP)
    private val lock = SynchronizedObject()
    private val calls = OneAtATime(scope, lock, Subject::key, ::ask, ::keep, changed)

    /** What is known about the subject of [item]; null while nothing is. */
    fun known(item: QueueItem): Known? = Subject.of(item)?.let { s -> synchronized(lock) { known[s.key] } }

    /** The items whose subjects are wanted now: the one that plays, then the one up next. */
    fun want(items: List<QueueItem>): Unit = synchronized(lock) {
        val t = now()
        val subjects = items.mapNotNull { Subject.of(it) }.distinctBy { it.key }
        for (s in subjects) if (s.description != null && s.key !in known) known[s.key] = Known(read(s, s.description), t, asks = 0)
        val wanted = subjects.filter { s ->
            val k = known[s.key]
            when {
                k == null -> true
                k.failed -> t - k.askedAt >= RETRY_MS
                // Music Assistant may still be looking it up: asked again a little later, a few times.
                k.about == null && s.type == Subject.ARTIST -> k.asks < ASKS && t - k.askedAt >= AGAIN_MS
                else -> false
            }
        }
        calls.want(wanted)
    }

    /** Stops asking (the connection ends). */
    fun stop(): Unit = calls.stop()

    /** What Music Assistant keeps about [subject]; a failed call keeps what was known. */
    private suspend fun ask(subject: Subject): Known {
        val before = synchronized(lock) { known[subject.key] }
        val asks = (before?.asks ?: 0) + 1
        return try {
            Known(read(subject, descriptionOf(client.item(subject.type, subject.itemId, subject.provider))), now(), asks)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Known(before?.about, now(), asks, failed = true)
        }
    }

    /** What of [text] about [subject] can be shown. */
    private fun read(subject: Subject, text: String?): About? = if (subject.type == Subject.ARTIST) ArtistBio.of(text) else Description.of(text)

    /** Keeps the answer about [subject]; news unless it was known and keeps its text. */
    private fun keep(subject: Subject, answer: Known): Boolean {
        val before = known[subject.key]
        known[subject.key] = answer
        return before == null || before.about != answer.about
    }

    companion object {
        /** The subjects whose texts are kept: far more than play in an evening's queue around the one on stage. */
        const val KEEP = 64

        /** An artist without a text is asked about again after this long, should a song of theirs come again. */
        const val AGAIN_MS = 2 * 60_000L

        /** How often an artist without a text is asked about, the first time included. */
        const val ASKS = 3

        /** A call that failed is made again after this long. */
        const val RETRY_MS = 10 * 60_000L
    }
}
