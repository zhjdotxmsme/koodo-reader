package com.koodoreader.reader.shell

import com.koodoreader.core.data.dao.NoteDao
import com.koodoreader.core.data.entity.NoteEntity
import com.koodoreader.core.dbio.DataExport
import com.koodoreader.feature.stats.AnnotationEvent
import com.koodoreader.feature.stats.AnnotationEvents
import com.koodoreader.feature.stats.AnnotationStatsStore
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.platform.ReadingSessionWiring
import kotlinx.coroutines.flow.first

class RoomAnnotationStatsStore(
    private val noteDao: NoteDao,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) : AnnotationStatsStore {

    override suspend fun events(): List<AnnotationEvent> {
        val offset = ReadingSessionWiring.zoneOffsetMinutesAt(nowMillis())
        val rows = noteDao.observeAll().first().mapNotNull { it.toNoteRow(offset) }
        return AnnotationEvents.fromRows(rows)
    }

    private fun NoteEntity.toNoteRow(zoneOffsetMinutes: Int): AnnotationEvents.NoteRow? {
        val millis = annotationEventMillisOrNull(date, key, zoneOffsetMinutes)
            ?: return null // unparseable date AND non-timestamp key: never bucket into "today"
        val day = IsoDay.ofMillis(millis, zoneOffsetMinutes)
        val hasNote = !notes.isNullOrBlank()
        return AnnotationEvents.NoteRow(
            bookKey = bookKey.orEmpty(),
            hasNoteBody = hasNote,
            day = day,
        )
    }

    companion object {
        /**
         * Timestamp for a note's annotation event:
         *  1. `key` when it is a plausible epoch-millis timestamp (`> 100_000_000_000L`);
         *  2. `date` column (`yyyy-MM-dd`, `yyyy-MM-dd HH:mm:ss`, desktop JSON
         *     `{year,month,day}`, or epoch-ms string via [DataExport.parseDate]);
         *     calendar-only strings are shifted by the zone offset so
         *     `IsoDay.ofMillis` lands on that exact local calendar day;
         *  3. `null` — caller skips the row instead of attributing history to `now`.
         */
        internal fun annotationEventMillisOrNull(
            date: String?,
            key: String,
            zoneOffsetMinutes: Int = 0,
        ): Long? {
            key.toLongOrNull()?.let { if (it > 100_000_000_000L) return it }
            val trimmed = date?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            trimmed.toLongOrNull()?.let { ms ->
                return if (ms > 10_000_000_000L) ms else null
            }
            val parsed = DataExport.parseDate(trimmed) ?: return null
            return parsed.time - zoneOffsetMinutes * 60_000L
        }
    }
}
