package com.koodoreader.reader.shell

/**
 * Calibre-like fielded search for the library search box.
 *
 * Ported from readest's `fieldedQuery.ts` (#7370), trimmed to the fields this
 * schema actually has. `books` is frozen by schema.lock and carries only
 * key/name/author/description/md5/cover/format/publisher/size/page/path/
 * charset, so `series:`, `tag:`, `subject:` and calibre's `#custom` columns are
 * NOT accepted — naming a field that cannot be answered would silently return
 * nothing, which reads as "the search is broken".
 *
 * Grammar (same precedence as the original):
 *
 *     author:herbert                  field contains "herbert"
 *     subject:"science fiction"       quotes keep spaces in a value
 *     title:=dune                     `=` matches the whole value
 *     title:~^the                     `~` matches a regular expression
 *     a and b, a b, a or b, not a, ( )   `not` > `and` > `or`
 *
 * A word with no field prefix matches any field. Matching ignores case. A query
 * only switches to fielded mode when it names a KNOWN field, so "Re:Zero" or a
 * bare regular expression is searched exactly as before — that fallback is what
 * keeps the plain substring search working for everyone who never learned the
 * syntax.
 */
object LibraryQuery {

    /**
     * The field names a reader may type, mapped to the value they select.
     *
     * Calibre's aliases are kept where they are unambiguous; `series`/`tags`/
     * `subject` are deliberately absent (see the class comment).
     */
    private val FIELD_ALIASES: Map<String, (SortableBook) -> List<String>> = mapOf(
        "title" to { b -> listOfNotNull(b.name) },
        "author" to { b -> listOfNotNull(b.author) },
        "authors" to { b -> listOfNotNull(b.author) },
        "format" to { b -> listOfNotNull(b.format) },
        "formats" to { b -> listOfNotNull(b.format) },
        "publisher" to { b -> listOfNotNull(b.publisher) },
        "description" to { b -> listOfNotNull(b.description) },
        "comments" to { b -> listOfNotNull(b.description) },
    )

    /** Every field, for an unprefixed word. */
    private fun allValues(b: SortableBook): List<String> =
        listOfNotNull(b.name, b.author, b.format, b.publisher, b.description)

    private val FIELD_PREFIX = Regex("""^(#?[a-z_][a-z0-9_]*):""", RegexOption.IGNORE_CASE)

    // ---------------------------------------------------------------- types

    private sealed interface Node {
        data class Term(val field: String?, val matches: (String) -> Boolean) : Node
        data class Not(val node: Node) : Node
        data class And(val nodes: List<Node>) : Node
        data class Or(val nodes: List<Node>) : Node
    }

    private sealed interface Token {
        data object Open : Token
        data object Close : Token
        data class Word(val text: String, val quoted: Boolean) : Token
    }

    /**
     * Parse [query] into a predicate, or return null when the query names no
     * known field — the caller then keeps its plain substring search.
     */
    fun parse(query: String): ((SortableBook) -> Boolean)? {
        val tokens = tokenize(query)
        if (tokens.none { it is Token.Word && fieldOf(it.text) != null }) return null
        val state = Parser(tokens)
        val node = state.parseOr() ?: return null
        return { book -> node.matches(book) }
    }

    /** True when [query] should be handled as a fielded query. */
    fun isFielded(query: String): Boolean =
        tokenize(query).any { it is Token.Word && fieldOf(it.text) != null }

    private fun Node.matches(book: SortableBook): Boolean = when (this) {
        is Node.Term -> {
            val values = field?.let { f -> FIELD_ALIASES[f]?.invoke(book) } ?: allValues(book)
            values.any(matches)
        }
        is Node.Not -> !node.matches(book)
        is Node.And -> nodes.all { it.matches(book) }
        is Node.Or -> nodes.any { it.matches(book) }
    }

    // ------------------------------------------------------------- tokenizer

    private fun isSpace(ch: Char) = ch.isWhitespace()

    /**
     * One word starting at [start]: a quoted value, optionally after `field:`,
     * or a run up to a space or a parenthesis.
     *
     * Mirrors the original's care around `~` regular expressions: a backslash
     * escapes the next character and `[...]` is a character class, so
     * `title:~\)` keeps its `)` instead of closing the enclosing group.
     */
    private fun readWord(query: String, start: Int): Pair<String, Int> {
        var i = start
        var inField = false
        var isRegex = false
        var inClass = false
        var depth = 0
        while (i < query.length) {
            val ch = query[i]
            if (ch == '"') {
                val close = query.indexOf('"', i + 1)
                val end = if (close == -1) query.length else close + 1
                return query.substring(start, end) to end
            }
            if (isSpace(ch)) break
            if (isRegex && ch == '\\') {
                i += 2
                continue
            }
            when {
                inClass -> if (ch == ']') inClass = false
                ch == ':' && !inField -> {
                    inField = true
                    isRegex = query.getOrNull(i + 1) == '~'
                }
                isRegex && ch == '[' -> inClass = true
                ch == '(' -> {
                    if (!inField) break
                    depth++
                }
                ch == ')' -> {
                    if (depth == 0) break
                    depth--
                }
            }
            i++
        }
        return query.substring(start, i) to i
    }

    private fun tokenize(query: String): List<Token> {
        val tokens = ArrayList<Token>()
        var depth = 0
        var i = 0
        while (i < query.length) {
            val ch = query[i]
            when {
                isSpace(ch) -> i++
                ch == '(' -> {
                    depth++
                    tokens.add(Token.Open)
                    i++
                }
                ch == ')' -> {
                    // A stray ")" closes nothing; drop it rather than end the
                    // whole query there.
                    if (depth > 0) {
                        depth--
                        tokens.add(Token.Close)
                    }
                    i++
                }
                else -> {
                    val (text, end) = readWord(query, i)
                    val quoted = text.startsWith("\"")
                    tokens.add(Token.Word(text, quoted))
                    i = end
                }
            }
        }
        return tokens
    }

    private fun unquote(value: String): String =
        if (!value.startsWith("\"")) value
        else if (value.length > 1 && value.endsWith("\"")) value.substring(1, value.length - 1)
        else value.substring(1)

    private class Fielded(val field: String, val value: String)

    /** The canonical field a word names, or null when it names none. */
    private fun fieldOf(text: String): Fielded? {
        val prefix = FIELD_PREFIX.find(text) ?: return null
        val name = prefix.groupValues[1].lowercase()
        val field = FIELD_ALIASES.keys.firstOrNull { it == name } ?: return null
        val value = unquote(text.substring(prefix.value.length))
        // "Language: A Biography" is a title with a colon, not an empty field.
        if (value.isEmpty()) return null
        return Fielded(field, value)
    }

    // --------------------------------------------------------------- matcher

    private fun containsMatcher(text: String): (String) -> Boolean {
        val needle = text.lowercase()
        return { value -> value.lowercase().contains(needle) }
    }

    private fun valueMatcher(raw: String): (String) -> Boolean {
        if (raw.startsWith("=")) {
            val exact = raw.substring(1).trim().lowercase()
            return { value -> value.trim().lowercase() == exact }
        }
        if (raw.startsWith("~")) {
            return try {
                val pattern = Regex(raw.substring(1), RegexOption.IGNORE_CASE)
                val matcher: (String) -> Boolean = { value -> pattern.containsMatchIn(value) }
                matcher
            } catch (e: Exception) {
                // An unfinished pattern while typing: match it as plain text so
                // the list does not blank out mid-keystroke.
                containsMatcher(raw.substring(1))
            }
        }
        return containsMatcher(raw)
    }

    // ---------------------------------------------------------------- parser

    private class Parser(private val tokens: List<Token>) {
        private var pos = 0

        private fun atGroupEnd(): Boolean =
            pos >= tokens.size || tokens[pos] is Token.Close

        private fun isOperator(op: String): Boolean {
            val t = tokens.getOrNull(pos) as? Token.Word ?: return false
            return !t.quoted && t.text.equals(op, ignoreCase = true)
        }

        fun parseOr(): Node? {
            val nodes = ArrayList<Node>()
            while (true) {
                parseAnd()?.let(nodes::add)
                if (!isOperator("or")) break
                pos++
            }
            return combineOr(nodes)
        }

        private fun parseAnd(): Node? {
            val nodes = ArrayList<Node>()
            while (!atGroupEnd() && !isOperator("or")) {
                if (isOperator("and")) {
                    pos++
                    continue
                }
                parseNot()?.let(nodes::add)
            }
            return combineAnd(nodes)
        }

        private fun parseNot(): Node? {
            if (!isOperator("not")) return parsePrimary()
            pos++
            val node = parseNot() ?: return null
            return Node.Not(node)
        }

        private fun parsePrimary(): Node? {
            val token = tokens.getOrNull(pos) ?: return null
            if (token is Token.Close || isOperator("and") || isOperator("or")) return null
            pos++
            if (token is Token.Open) {
                val node = parseOr()
                if (tokens.getOrNull(pos) is Token.Close) pos++
                return node
            }
            val word = token as Token.Word
            val fielded = fieldOf(word.text)
            return if (fielded != null) {
                Node.Term(fielded.field, valueMatcher(fielded.value))
            } else {
                Node.Term(null, containsMatcher(unquote(word.text)))
            }
        }

        private fun combineAnd(nodes: List<Node>): Node? = when (nodes.size) {
            0 -> null
            1 -> nodes.single()
            else -> Node.And(nodes)
        }

        private fun combineOr(nodes: List<Node>): Node? = when (nodes.size) {
            0 -> null
            1 -> nodes.single()
            else -> Node.Or(nodes)
        }
    }
}
