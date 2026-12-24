package com.koodoreader.reader.shell.stats

import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.feature.stats.IsoDay
import com.koodoreader.feature.stats.ReadingGoals
import com.koodoreader.feature.stats.ReadingSession
import com.koodoreader.reader.shell.NoteListItem
import com.koodoreader.reader.shell.org.BookOrgSnapshot
import java.util.Calendar
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BadgeAndPrivacyLogicTest {

    @Test
    fun `streak_7 badge reads longestStreak and targets seven days`() {
        val partial = AchievementsLogic.compute(
            BadgeInput(activeDays = 60, goalMetDays = 45, longestStreak = 5),
        ).first { it.id == "streak_7" }
        assertEquals(5L, partial.current)
        assertEquals(7L, partial.target)
        assertFalse(partial.unlocked)
        assertEquals(5f / 7f, partial.fraction)

        val full = AchievementsLogic.compute(
            BadgeInput(activeDays = 60, goalMetDays = 45, longestStreak = 7),
        ).first { it.id == "streak_7" }
        assertEquals(7L, full.current)
        assertTrue(full.unlocked)
    }

    @Test
    fun `summarizeStreaks longestStreak uses reading days when goals off and goal days when on`() {
        val seconds = mapOf(
            1L to 2_000L,
            2L to 100L,
            3L to 2_000L,
        )
        val offGoals = ReadingGoals(dailyWords = 0, dailyMinutes = 0, yearlyBooks = 0)
        assertEquals(3, GoalCalendarLogic.summarizeStreaks(seconds, emptyMap(), offGoals, 10L).third)

        val timeGoal = ReadingGoals(dailyWords = 0, dailyMinutes = 10, yearlyBooks = 0)
        // Only days 1 and 3 reach 600s, so longest goal streak is 1 while reading streak is 3.
        assertEquals(1, GoalCalendarLogic.summarizeStreaks(seconds, emptyMap(), timeGoal, 10L).third)
    }

    @Test
    fun `buildStatsBadgeInput excludes hidden books and applies canonical badge rules`() {
        val books = listOf(
            BookEntity(key = "b1", name = "One", format = "epub"),
            BookEntity(key = "b2", name = "Secret", format = "epub", isPrivate = true),
            BookEntity(key = "b3", name = "Three", format = "pdf"),
        )
        val hidden = setOf("b2")
        val sessions = listOf(
            session("s1", "b1", epochDay = 10, hour = 23, seconds = 120L),
            session("s2", "b1", epochDay = 11, hour = 6, seconds = 90L),
            // Hidden book session: must not contribute to seconds, night days or streaks.
            session("s3", "b2", epochDay = 12, hour = 23, seconds = 999L),
            // Too short (<60s): counts to seconds but never to night days.
            session("s4", "b3", epochDay = 13, hour = 22, seconds = 30L),
        )
        val annotations = listOf(
            note("n1", "b1", AnnotationKind.HIGHLIGHT),
            note("n2", "b1", AnnotationKind.NOTE),
            note("n3", "b2", AnnotationKind.HIGHLIGHT),
            note("n4", "b2", AnnotationKind.NOTE),
            note("n5", "b1", AnnotationKind.BOOKMARK),
        )
        val progress = mapOf("b1" to 0.5, "b2" to 1.0, "b3" to 0.995)
        val goals = ReadingGoals(dailyWords = 0, dailyMinutes = 0, yearlyBooks = 0)

        val input = buildStatsBadgeInput(
            books = books,
            hiddenBookKeys = hidden,
            sessions = sessions,
            manualEntries = emptyList(),
            annotations = annotations,
            savedWordsCount = 4,
            progressFractions = progress,
            orgSnapshot = BookOrgSnapshot(),
            goals = goals,
            todayEpochDay = 20,
        )

        assertEquals(240L, input.totalSeconds)
        assertEquals(2, input.highlights) // 划线口径含带想法的划线（排除书签）
        assertEquals(1, input.notes)
        assertEquals(1, input.finishedBooks)
        assertEquals(1, input.nightDays)
        assertEquals(1, input.morningDays)
        assertEquals(4, input.savedWords)
        assertEquals(2, input.formatsRead)

        // Deterministic and identical whenever callers pass the canonical inputs.
        val secondCall = buildStatsBadgeInput(
            books = books,
            hiddenBookKeys = hidden,
            sessions = sessions,
            manualEntries = emptyList(),
            annotations = annotations,
            savedWordsCount = 4,
            progressFractions = progress,
            orgSnapshot = BookOrgSnapshot(),
            goals = goals,
            todayEpochDay = 20,
        )
        assertEquals(
            AchievementsLogic.compute(input),
            AchievementsLogic.compute(secondCall),
        )
    }

    private fun session(key: String, bookKey: String, epochDay: Long, hour: Int, seconds: Long): ReadingSession {
        val iso = IsoDay.ofEpochDay(epochDay)
        val start = Calendar.getInstance().apply {
            clear()
            set(iso.year, iso.month - 1, iso.day, hour, 0, 0)
        }.timeInMillis
        return ReadingSession(
            key = key,
            bookKey = bookKey,
            day = iso,
            seconds = seconds,
            startMillis = start,
            endMillis = start + seconds * 1000L,
        )
    }

    private fun note(key: String, bookKey: String, kind: AnnotationKind): NoteListItem =
        NoteListItem(
            key = key,
            bookKey = bookKey,
            kind = kind,
            selectedText = "text",
            noteText = if (kind == AnnotationKind.NOTE) "thought" else "",
            chapter = "1",
            percentage = "10%",
            cfi = null,
        )
}
