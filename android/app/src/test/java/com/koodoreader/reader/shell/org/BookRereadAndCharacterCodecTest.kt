package com.koodoreader.reader.shell.org

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BookRereadAndCharacterCodecTest {

    @Test
    fun `reread rounds round trip preserves open and closed rounds`() {
        val rounds = listOf(
            RereadRound(round = 1, startedAt = 1_700_000_000_000L, finishedAt = 1_700_100_000_000L),
            RereadRound(round = 2, startedAt = 1_700_200_000_000L, finishedAt = null),
        )
        val encoded = encodeRounds(rounds)
        assertEquals(rounds, decodeRounds(encoded))
    }

    @Test
    fun `reread rounds decode handles null blank and damaged lines`() {
        assertEquals(emptyList<RereadRound>(), decodeRounds(null))
        assertEquals(emptyList<RereadRound>(), decodeRounds(""))
        assertEquals(emptyList<RereadRound>(), decodeRounds("   \n  "))

        val raw = buildString {
            appendLine("1;1700000000000;1700001000000")
            appendLine("garbage line")
            appendLine("not-a-number;1700;1701")
            appendLine("2;not-long;")
            appendLine("-3;1700;")
            appendLine("4;1700;bad-finished")
            appendLine("5;1700002000000;")
        }
        assertEquals(
            listOf(
                RereadRound(round = 1, startedAt = 1_700_000_000_000L, finishedAt = 1_700_001_000_000L),
                RereadRound(round = 5, startedAt = 1_700_002_000_000L, finishedAt = null),
            ),
            decodeRounds(raw),
        )
    }

    @Test
    fun `reread rounds decode deduplicates by round keeping last valid entry sorted`() {
        val raw = "3;30;31\n2;20;\n3;33;35\n2;21;22"
        assertEquals(
            listOf(
                RereadRound(2, 21L, 22L),
                RereadRound(3, 33L, 35L),
            ),
            decodeRounds(raw),
        )
    }

    @Test
    fun `book characters round trip preserves delimiters newlines unicode and trailing empty fields`() {
        val characters = listOf(
            BookCharacter(
                id = "c-1",
                name = "张三|主角\n二世",
                role = "Protagonist / 主角: 100%",
                note = "第一行|分隔符\n第二行 + plus & percent %\n尾部|",
                relations = "",
            ),
            BookCharacter(
                id = "c-2",
                name = "Alice",
                relations = "与张三 | 同事\n亦敌亦友",
            ),
            BookCharacter(id = "c-3", name = "Empty fields"),
        )
        val encoded = encodeCharacters(characters)
        assertEquals(characters, decodeCharacters(encoded))
    }

    @Test
    fun `book characters codec handles empty input and skips corrupt rows`() {
        assertEquals(emptyList<BookCharacter>(), decodeCharacters(null))
        assertEquals(emptyList<BookCharacter>(), decodeCharacters(""))

        val valid = encodeCharacters(listOf(BookCharacter("ok", "Alice", "Lead", "note", "rel")))
        val raw = listOf(
            "",
            "only|two|fields",
            "bad%ZZ|name|role|note|rel",
            "a|b|c|d|e|f",
            valid,
            valid, // duplicate id ignored
        ).joinToString("\n")

        assertEquals(listOf(BookCharacter("ok", "Alice", "Lead", "note", "rel")), decodeCharacters(raw))
        assertTrue(decodeCharacters("garbage-without-delimiters").isEmpty())
    }
}
