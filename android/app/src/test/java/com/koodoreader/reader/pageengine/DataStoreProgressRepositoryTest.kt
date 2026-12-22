package com.koodoreader.reader.pageengine

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.koodoreader.engine.layout.page.ReadingPosition
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DataStoreProgressRepositoryTest {

    @TempDir
    lateinit var tempDir: File

    private fun createRepository() = DataStoreProgressRepository(
        PreferenceDataStoreFactory.create { File(tempDir, "progress_test.preferences_pb") }
    )

    @Test
    fun `save and load round trip`() = runTest {
        val repo = createRepository()
        val position = ReadingPosition(
            chapterHref = "ch-2.xhtml",
            sectionIndex = 1,
            fraction = 0.42f,
            cfi = "epubcfi(/6/2!/4/2/2/1:0)",
        )

        repo.save("book-1", position)
        val loaded = repo.load("book-1")

        assertEquals(position, loaded)
    }

    @Test
    fun `load returns null when no progress saved`() = runTest {
        val repo = createRepository()
        assertNull(repo.load("unknown-book"))
    }

    @Test
    fun `flow emits updates`() = runTest {
        val repo = createRepository()
        val first = repo.flow("book-2").first()
        assertNull(first)

        val position = ReadingPosition("ch-1.xhtml", 0, 0.1f, null)
        repo.save("book-2", position)

        val second = repo.flow("book-2").first()
        assertEquals(position, second)
    }

    @Test
    fun `delete removes saved progress`() = runTest {
        val repo = createRepository()
        repo.save("book-3", ReadingPosition("ch-1.xhtml", 0, 0f, null))
        assertTrue(repo.load("book-3") != null)

        repo.delete("book-3")
        assertNull(repo.load("book-3"))
    }

    @Test
    fun `books are isolated by id`() = runTest {
        val repo = createRepository()
        val posA = ReadingPosition("a.xhtml", 0, 0.1f, null)
        val posB = ReadingPosition("b.xhtml", 1, 0.2f, null)

        repo.save("book-a", posA)
        repo.save("book-b", posB)

        assertEquals(posA, repo.load("book-a"))
        assertEquals(posB, repo.load("book-b"))
    }
}
