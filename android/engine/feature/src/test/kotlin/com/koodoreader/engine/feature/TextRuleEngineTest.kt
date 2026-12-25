package com.koodoreader.engine.feature

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextRuleEngineTest {

    private val engine = TextRuleEngine()

    private fun rule(
        id: String = "r",
        pattern: String,
        replacement: String = "",
        enabled: Boolean = true,
        isRegex: Boolean = false,
        type: String = TextRule.TYPE_REPLACE,
    ) = TextRule(
        id = id,
        pattern = pattern,
        replacement = replacement,
        enabled = enabled,
        isRegex = isRegex,
        type = type,
    )

    @Test
    fun `plain rule replaces every literal occurrence`() {
        val result = engine.apply("foo bar foo", listOf(rule(pattern = "foo", replacement = "baz")))
        assertEquals("baz bar baz", result.text)
        assertFalse(result.hasWarnings)
    }

    @Test
    fun `plain rules treat the pattern literally`() {
        val result = engine.apply("a.b axb", listOf(rule(pattern = "a.b", replacement = "-")))
        assertEquals("- axb", result.text)
    }

    @Test
    fun `plain replacement does not interpret dollar group references`() {
        val result = engine.apply("price", listOf(rule(pattern = "price", replacement = "\$1")))
        assertEquals("\$1", result.text)
    }

    @Test
    fun `regex rule keeps group references in the replacement`() {
        val result = engine.apply(
            "2024-01-02",
            listOf(
                rule(
                    pattern = "(\\d{4})-(\\d{2})-(\\d{2})",
                    replacement = "\$3/\$2/\$1",
                    isRegex = true,
                ),
            ),
        )
        assertEquals("02/01/2024", result.text)
        assertFalse(result.hasWarnings)
    }

    @Test
    fun `rules are applied in order and feed the next rule`() {
        val result = engine.apply(
            "a",
            listOf(
                rule(id = "1", pattern = "a", replacement = "b"),
                rule(id = "2", pattern = "b", replacement = "c"),
            ),
        )
        assertEquals("c", result.text)
    }

    @Test
    fun `disabled rules are skipped`() {
        val result = engine.apply(
            "a",
            listOf(rule(pattern = "a", replacement = "b", enabled = false)),
        )
        assertEquals("a", result.text)
        assertFalse(result.hasWarnings)
    }

    @Test
    fun `highlight rules never mutate the text`() {
        val rules = listOf(
            rule(pattern = "a", replacement = "X", type = TextRule.TYPE_HIGHLIGHT),
            rule(id = "2", pattern = "a", replacement = "Y"),
        )
        assertEquals("Y", engine.apply("a", rules).text)
        assertEquals("a", engine.apply("a", rules.take(1)).text)
    }

    @Test
    fun `delete rules remove their matches`() {
        val result = engine.apply(
            "foobarbaz",
            listOf(rule(pattern = "bar", replacement = "IGNORED", type = TextRule.TYPE_DELETE)),
        )
        assertEquals("foobaz", result.text)
    }

    @Test
    fun `invalid regex is skipped and reported as a warning`() {
        val result = engine.apply(
            "abc",
            listOf(
                rule(id = "bad", pattern = "[", isRegex = true),
                rule(id = "good", pattern = "b", replacement = "B"),
            ),
        )
        assertEquals("aBc", result.text)
        assertEquals(1, result.warningCount)
        assertTrue(result.warnings[0].contains("invalid"))
        assertTrue(result.warnings[0].contains("bad"))
    }

    @Test
    fun `empty pattern is skipped and reported as a warning`() {
        val result = engine.apply("abc", listOf(rule(id = "empty", pattern = "")))
        assertEquals("abc", result.text)
        assertEquals(1, result.warningCount)
        assertTrue(result.warnings[0].contains("empty pattern"))
    }

    @Test
    fun `case sensitivity is configurable`() {
        val caseSensitive = TextRuleEngine(caseSensitive = true)
        val insensitive = TextRuleEngine(caseSensitive = false)
        val rules = listOf(rule(pattern = "foo", replacement = "bar"))

        assertEquals("FOO bar", caseSensitive.apply("FOO foo", rules).text)
        assertEquals("bar bar", insensitive.apply("FOO foo", rules).text)
    }

    @Test
    fun `blank and empty input is returned untouched`() {
        assertEquals("", engine.apply("", emptyList()).text)
        assertEquals("", engine.apply("", listOf(rule(pattern = "a", replacement = "b"))).text)
        assertEquals("   ", engine.apply("   ", listOf(rule(pattern = "a", replacement = "b"))).text)
    }

    @Test
    fun `validate reports compilable patterns`() {
        assertTrue(engine.validate("a+b", true))
        assertTrue(engine.validate("[", false))
        assertFalse(engine.validate("[", true))
        assertFalse(engine.validate("(unclosed", true))
    }

    @Test
    fun `regex arithmetic offsets the first capture group`() {
        val engine = TextRuleEngine()
        val rules = listOf(
            rule(pattern = "第(\\d+)章", replacement = "第\${+1}章", isRegex = true),
        )
        val result = engine.apply("第3章 内容 第9章 尾", rules)
        assertEquals("第4章 内容 第10章 尾", result.text)
    }

    @Test
    fun `regex inline case folding ignores letter case`() {
        val engine = TextRuleEngine()
        val rules = listOf(
            rule(pattern = "(?i)hello", replacement = "X", isRegex = true),
        )
        val result = engine.apply("HeLLo world", rules)
        assertEquals("X world", result.text)
    }

    @Test
    fun `arithmetic token on a non-numeric group stays untouched`() {
        val engine = TextRuleEngine()
        val rules = listOf(
            rule(pattern = "(name)", replacement = "\${+5}", isRegex = true),
        )
        val result = engine.apply("his name is", rules)
        assertEquals("his \${+5} is", result.text)
        assertTrue(result.hasWarnings)
    }

    @Test
    fun `arithmetic expands alongside dollar group references and literal backslashes`() {
        val result = engine.apply(
            "3 alpha",
            listOf(
                rule(
                    pattern = "(\\d+)\\s+(\\w+)",
                    replacement = "\${+1}-$2-\${2}",
                    isRegex = true,
                ),
            ),
        )
        assertEquals("4-alpha-alpha", result.text)
        assertFalse(result.hasWarnings, "unexpected warnings: ${result.warnings}")
    }

    @Test
    fun `arithmetic plus dollar2 and backslash on matching chapter line`() {
        val result = engine.apply(
            "第3章 正文",
            listOf(
                rule(
                    pattern = "第(\\d+)章\\s+(\\S+)",
                    replacement = "第\${+1}章 \$2 \\目录 \${2}",
                    isRegex = true,
                ),
            ),
        )
        assertEquals("第4章 正文 \\目录 正文", result.text)
        assertFalse(result.hasWarnings, "unexpected warnings: ${result.warnings}")
    }

    @Test
    fun `multiply divide and decimal arithmetic work without long overflow`() {
        val mul = engine.apply("5", listOf(rule(pattern = "(\\d+)", replacement = "\${*3}", isRegex = true)))
        assertEquals("15", mul.text)

        val div = engine.apply("5", listOf(rule(pattern = "(\\d+)", replacement = "\${/2}", isRegex = true)))
        assertEquals("2.5", div.text)

        val divExact = engine.apply("10", listOf(rule(pattern = "(\\d+)", replacement = "\${/2}", isRegex = true)))
        assertEquals("5", divExact.text)

        val divRecurring = engine.apply("1", listOf(rule(pattern = "(\\d+)", replacement = "\${/3}", isRegex = true)))
        assertEquals("0.3333333333", divRecurring.text)

        val dec = engine.apply("0.5", listOf(rule(pattern = "([0-9.]+)", replacement = "\${+1}", isRegex = true)))
        assertEquals("1.5", dec.text)

        val minus = engine.apply("1", listOf(rule(pattern = "(-?\\d+)", replacement = "\${-2}", isRegex = true)))
        assertEquals("-1", minus.text)

        val big = engine.apply(
            "9000000000000000000000000000",
            listOf(rule(pattern = "(\\d+)", replacement = "\${+1}", isRegex = true)),
        )
        assertEquals("9000000000000000000000000001", big.text)
    }

    @Test
    fun `division by zero and non numeric group keep original token with warning`() {
        val divZero = engine.apply("10", listOf(rule(pattern = "(\\d+)", replacement = "\${/0}", isRegex = true)))
        assertEquals("\${/0}", divZero.text)
        assertTrue(divZero.hasWarnings)

        val nonNum = engine.apply("abc", listOf(rule(pattern = "(\\w+)", replacement = "x\${*2}y", isRegex = true)))
        assertEquals("x\${*2}y", nonNum.text)
        assertTrue(nonNum.hasWarnings)
    }

    @Test
    fun `explicit braced group references and out of range groups never leak raw dollar syntax`() {
        val ok = engine.apply(
            "ab",
            listOf(rule(pattern = "(a)(b)", replacement = "\${2}\${1}", isRegex = true)),
        )
        assertEquals("ba", ok.text)
        assertFalse(ok.hasWarnings)

        val outOfRange = engine.apply(
            "3b",
            listOf(rule(pattern = "(\\d+)(b)", replacement = "\${99}|\$99|\${+1}", isRegex = true)),
        )
        assertEquals("\${99}|\$99|4", outOfRange.text)
        assertTrue(outOfRange.hasWarnings)
    }
}
