package com.koodoreader.reader.shell.org

import android.content.Context
import android.content.SharedPreferences
import com.koodoreader.reader.shell.ReaderProgressPrefs
import java.net.URLEncoder

/**
 * One reading round of a book (round 1 = first read).
 *
 * [finishedAt] is null while the round is still in progress.
 */
data class RereadRound(
    val round: Int,
    val startedAt: Long,
    val finishedAt: Long?,
)

/**
 * Pure line codec (`round;startedAt;finishedAt` per line, `\n` between rows).
 *
 * Never uses `org.json` so plain-JVM unit tests (`returnDefaultValues = true`)
 * exercise the exact production encoder/decoder. Malformed rows are skipped
 * individually rather than failing the whole file.
 */
fun encodeRounds(rounds: List<RereadRound>): String =
    rounds.joinToString("\n") { r ->
        "${r.round};${r.startedAt};${r.finishedAt?.toString().orEmpty()}"
    }

fun decodeRounds(raw: String?): List<RereadRound> {
    if (raw.isNullOrBlank()) return emptyList()
    val byRound = LinkedHashMap<Int, RereadRound>()
    for (line in raw.split('\n')) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        val parts = trimmed.split(";")
        if (parts.size != 3) continue
        val round = parts[0].trim().toIntOrNull() ?: continue
        val startedAt = parts[1].trim().toLongOrNull() ?: continue
        val finishedToken = parts[2].trim()
        val finishedAt: Long? = if (finishedToken.isEmpty() || finishedToken == "-") {
            null
        } else {
            finishedPartOrNull(finishedToken) ?: continue
        }
        if (round <= 0) continue
        byRound[round] = RereadRound(round = round, startedAt = startedAt, finishedAt = finishedAt)
    }
    return byRound.values.sortedBy { it.round }
}

private fun finishedPartOrNull(token: String): Long? = token.toLongOrNull()

/**
 * Multi-round re-read ("二刷/多轮重读") bookkeeping stored purely in
 * SharedPreferences (`book_reread_prefs`), leaving the frozen Room tables alone.
 *
 * Model: the persisted list holds archived (completed) rounds followed by the
 * current open round (`finishedAt == null`). Before the first reread starts the
 * store reads as round 1 with no completed rounds; calling [startNewRound]
 * closes round 1 (recording its completion timestamp) and opens round 2 while
 * resetting only the current CFI/fraction via [ReaderProgressPrefs.resetPositionOnly].
 * First-finish `done:` timestamps are intentionally preserved.
 */
class BookRereadStore(context: Context) {

    private val appContext = context.applicationContext
    private val sp: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Current round number; defaults to 1 when never reread. */
    fun currentRound(bookKey: String): Int =
        rounds(bookKey).maxOfOrNull { it.round }?.coerceAtLeast(1) ?: 1

    /** All known rounds (archived rounds + the open current round). */
    fun rounds(bookKey: String): List<RereadRound> {
        val decoded = decodeRounds(sp.getString(prefsKey(bookKey), null))
        return if (decoded.isEmpty()) {
            listOf(RereadRound(round = 1, startedAt = 0L, finishedAt = null))
        } else {
            decoded
        }
    }

    /** Number of rounds already finished (round 1 counts once closed). */
    fun completedRoundsCount(bookKey: String): Int =
        rounds(bookKey).count { it.finishedAt != null }

    /**
     * Archive/close the current open round and open `round = prevRound + 1`.
     * Clears only the current reading position (CFI/fraction); leaves `done:`
     * (first-finish time) and `ts:` intact. Shelf status updates (e.g. setting
     * status back to READING) are left to the caller via BookOrgStore.
     */
    fun startNewRound(bookKey: String, now: Long = System.currentTimeMillis()) {
        if (bookKey.isBlank()) return
        val closed = rounds(bookKey).map { r ->
            if (r.finishedAt == null) r.copy(finishedAt = now) else r
        }
        val nextRoundNumber = (closed.maxOfOrNull { it.round } ?: 0) + 1
        val updated = closed + RereadRound(round = nextRoundNumber, startedAt = now, finishedAt = null)
        sp.edit().putString(prefsKey(bookKey), encodeRounds(updated)).apply()
        ReaderProgressPrefs(appContext).resetPositionOnly(bookKey)
    }

    /** Locale key for displaying a round label; replace `{round}` with the number. */
    fun roundLabelKey(round: Int): String =
        if (round <= 1) "First read" else "Reread round {round}"

    private fun prefsKey(bookKey: String): String =
        "rounds:" + URLEncoder.encode(bookKey, "UTF-8")

    private companion object {
        const val PREFS_NAME = "book_reread_prefs"
    }
}
