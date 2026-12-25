package com.koodoreader.engine.feature

/**
 * Ordered text-replacement engine — the native counterpart of the desktop
 * reader pipeline (`getTextRules()` → apply each rule in list order).
 *
 * Behaviour parity notes:
 *  - Rules are applied **in the given order**; the output of one rule feeds the
 *    next (`String.replace` chaining on the desktop).
 *  - `plain` rules match literally (the pattern is escaped, like the desktop
 *    `escapeRegExp` usage) and their replacement is taken literally too, so a
 *    `$` in the replacement is not read as a group reference.
 *  - `regex` rules keep group references (`$1`) in the replacement, matching the
 *    desktop comment in `src/utils/reader/ttsUtil.ts`.
 *  - An invalid regex must never break the reader: it is skipped and reported in
 *    [Result.warnings].
 *  - `highlight` rules are decoration only and are ignored here.
 *
 * Not thread-safe by itself (stateless, so instances are freely shareable).
 *
 * @param caseSensitive when false, matching ignores case (P6 card requirement;
 *   the desktop pipeline is always case sensitive).
 */
class TextRuleEngine(
    private val caseSensitive: Boolean = true,
) {

    /** Outcome of an [apply] call. [warnings] is empty when everything was applied. */
    data class Result(val text: String, val warnings: List<String>) {
        val hasWarnings: Boolean get() = warnings.isNotEmpty()
        val warningCount: Int get() = warnings.size
    }

    /**
     * Apply every enabled, transforming rule to [text] in order.
     *
     * @return the transformed text plus one warning per skipped rule.
     */
    fun apply(text: String, rules: List<TextRule>): Result {
        if (rules.isEmpty()) return Result(text, emptyList())

        var current = text
        val warnings = ArrayList<String>()

        for (rule in rules) {
            if (!rule.enabled) continue
            if (rule.type == TextRule.TYPE_HIGHLIGHT) continue

            val pattern = rule.pattern
            if (pattern.isEmpty()) {
                warnings += "rule '${rule.id}': empty pattern skipped"
                continue
            }

            val regex = try {
                compile(pattern, rule.isRegex)
            } catch (e: Exception) {
                warnings += "rule '${rule.id}': invalid ${if (rule.isRegex) "regex" else "pattern"} " +
                    "'$pattern' skipped (${e.message ?: e::class.simpleName})"
                continue
            }

            val replacement = if (rule.type == TextRule.TYPE_DELETE) "" else rule.replacement
            current = if (rule.isRegex && replacement.contains("\${")) {
                // D-EDIT-02 arithmetic + group refs: ${+N}/${-N}/${*N}/${/N} offset
                // group 1 arithmetically; $1/$2/${1} expand to group text. The
                // Regex.replace(input, transform) lambda inserts its result
                // LITERALLY, so backslashes (`\path`) and `$` in group text are
                // never re-interpreted or corrupted by escapeReplacement.
                try {
                    val ruleWarnings = LinkedHashSet<String>()
                    val replaced = regex.replace(current) { m ->
                        val (expanded, tokenWarnings) = expandReplacementTokens(replacement, m)
                        ruleWarnings.addAll(tokenWarnings)
                        expanded
                    }
                    if (ruleWarnings.isNotEmpty()) {
                        warnings += ruleWarnings.map { "rule '${rule.id}': $it" }
                    }
                    replaced
                } catch (e: Exception) {
                    warnings += "rule '${rule.id}': replacement failed " +
                        "(${e.message ?: e::class.simpleName}) skipped"
                    current
                }
            } else {
                try {
                    regex.replace(current, escapeReplacement(replacement, rule.isRegex))
                } catch (e: Exception) {
                    warnings += "rule '${rule.id}': replacement failed " +
                        "(${e.message ?: e::class.simpleName}) skipped"
                    current
                }
            }
        }
        return Result(current, warnings)
    }

    /** Convenience wrapper when the caller does not care about warnings. */
    fun applyToText(text: String, rules: List<TextRule>): String = apply(text, rules).text

    /** True when [pattern] compiles under the rule's mode (used by the settings UI). */
    fun validate(pattern: String, isRegex: Boolean): Boolean = try {
        compile(pattern, isRegex)
        true
    } catch (e: Exception) {
        false
    }

    private fun compile(pattern: String, isRegex: Boolean): Regex {
        val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        return if (isRegex) Regex(pattern, options) else Regex(Regex.escape(pattern), options)
    }

    /**
     * Kotlin's [Regex.replace] treats `$` as a group reference and `\` as an
     * escape. Regex rules keep `$` (desktop parity) but backslashes are escaped;
     * plain rules escape both so `$` stays literal.
     */
    private fun escapeReplacement(replacement: String, isRegex: Boolean): String {
        if (replacement.isEmpty()) return ""
        val sb = StringBuilder(replacement.length + 8)
        for (c in replacement) {
            when {
                c == '\\' -> sb.append("\\\\")
                c == '$' && !isRegex -> sb.append("\\$")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * D-EDIT-02 token expansion for `${...}` regex replacements.
     *
     * Scans [template] left-to-right and returns `(expandedText, warnings)`:
     *  - `${+N}` / `${-N}` / `${*N}` / `${/N}` apply `+ - * /` to capture group 1's
     *    number via [BigDecimal] (no Long overflow, no NaN/Infinity; division uses
     *    scale 10 `HALF_UP` then `stripTrailingZeros().toPlainString()`). Division
     *    by zero or non-numeric group 1 keeps the original token verbatim and warns.
     *  - `$1`..`$99` (including `${1}`) expand to `match.groups[idx]?.value ?: ""`.
     *    Out-of-range group indices keep the original token verbatim and warn.
     *  - All other characters — including `\` — are kept literally untouched.
     */
    internal fun expandReplacementTokens(
        template: String,
        match: MatchResult,
    ): Pair<String, List<String>> {
        val out = StringBuilder(template.length + 16)
        val warnings = ArrayList<String>()
        // Kotlin MatchResult 无 groupCount 属性；groupValues 含 group 0，故 size - 1 即最大组号。
        val groupCount = (match.groupValues.size - 1).coerceAtLeast(0)
        var i = 0
        while (i < template.length) {
            val c = template[i]
            if (c != '$' || i + 1 >= template.length) {
                out.append(c)
                i++
                continue
            }
            val next = template[i + 1]
            if (next == '{') {
                val end = template.indexOf('}', i + 2)
                if (end < 0) {
                    out.append(template, i, template.length)
                    break
                }
                val token = template.substring(i, end + 1)
                val inner = template.substring(i + 2, end).trim()
                val arithMatch = ARITHMETIC_EXPR.matchEntire(inner)
                when {
                    arithMatch != null -> {
                        val op = arithMatch.groupValues[1][0]
                        val operandText = arithMatch.groupValues[2]
                        val operand = operandText.toBigDecimalOrNull()
                        val base = match.groups[1]?.value?.trim()?.toBigDecimalOrNull()
                        if (operand == null || base == null) {
                            warnings += "arithmetic token '$token' skipped (group 1 '${match.groups[1]?.value}' is not numeric)"
                            out.append(token)
                        } else {
                            val value = try {
                                when (op) {
                                    '+' -> base.add(operand)
                                    '-' -> base.subtract(operand)
                                    '*' -> base.multiply(operand)
                                    '/' -> {
                                        if (operand.compareTo(java.math.BigDecimal.ZERO) == 0) {
                                            null
                                        } else {
                                            base.divide(operand, 10, java.math.RoundingMode.HALF_UP)
                                        }
                                    }
                                    else -> null
                                }?.stripTrailingZeros()?.toPlainString()
                            } catch (e: ArithmeticException) {
                                null
                            } catch (e: NumberFormatException) {
                                null
                            }
                            if (value == null) {
                                warnings += "arithmetic token '$token' could not be evaluated (e.g. division by zero); kept as-is"
                                out.append(token)
                            } else {
                                out.append(value)
                            }
                        }
                    }
                    inner.isNotEmpty() && inner.all { it.isDigit() } -> {
                        val idx = inner.toIntOrNull()
                        if (idx != null && idx in 0..groupCount) {
                            out.append(match.groups[idx]?.value.orEmpty())
                        } else {
                            warnings += "group reference '$token' is out of range (groupCount=${groupCount}); kept as-is"
                            out.append(token)
                        }
                    }
                    else -> {
                        warnings += "unrecognized replacement token '$token' kept as-is"
                        out.append(token)
                    }
                }
                i = end + 1
            } else if (next.isDigit()) {
                // $1..$99: greedy digits while the group index exists (Java Matcher parity).
                var groupIdx = next - '0'
                var j = i + 2
                while (j < template.length && template[j].isDigit()) {
                    val candidate = groupIdx * 10 + (template[j] - '0')
                    if (candidate in 0..groupCount && candidate > 0) {
                        groupIdx = candidate
                        j++
                    } else {
                        break
                    }
                }
                if (groupIdx in 0..groupCount) {
                    out.append(match.groups[groupIdx]?.value.orEmpty())
                } else {
                    warnings += "group reference '$${groupIdx}' is out of range; kept as-is"
                    out.append(template, i, j)
                }
                i = j
            } else {
                // Literal `$` (or `$x`) — lambda result is inserted literally.
                out.append('$')
                i++
            }
        }
        return out.toString() to warnings
    }

    private val ARITHMETIC_EXPR = Regex("""^([+\-*/])(\d+(?:\.\d+)?)$""")
}
