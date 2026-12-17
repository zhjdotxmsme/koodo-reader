package com.koodoreader.engine.layout.css

object CssParser {

    // Android 的 ICU regex 要求字面 '}' 也转义；JVM 的 java.util.regex 接受
    // 裸 '}'，所以单测发现不了——真机上 PatternNative.compileImpl 会抛
    // PatternSyntaxException（ExceptionInInitializerError）。
    private val blockPattern = Regex("""([^{}]+)\{([^{}]*)\}""")

    fun parse(text: String): List<CssRule> = buildList {
        for (match in blockPattern.findAll(text)) {
            val declarations = match.groupValues[2].split(';').mapNotNull { declaration ->
                val colon = declaration.indexOf(':').takeIf { it > 0 } ?: return@mapNotNull null
                val key = declaration.substring(0, colon).trim().lowercase()
                val value = declaration.substring(colon + 1).trim()
                if (key.isEmpty() || value.isEmpty()) return@mapNotNull null
                key to value
            }.toMap()
            if (declarations.isNotEmpty()) {
                add(CssRule(match.groupValues[1].trim(), declarations))
            }
        }
    }
}
