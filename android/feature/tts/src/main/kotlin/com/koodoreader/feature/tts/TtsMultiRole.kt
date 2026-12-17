package com.koodoreader.feature.tts

/**
 * Multi-role voice assignment (P1-3 gap 4).
 *
 * Dialogue lines are detected by a leading speaker marker (e.g. `张三：你好` /
 * `Alice: hi` / `— 你好`). Each distinct speaker gets a stable voice from the
 * configured pool, so a given character always sounds the same across the
 * chapter. Pure Kotlin — no Android dependency.
 */
object TtsMultiRole {

    /** A line with an assigned voice. */
    data class RoleLine(val text: String, val speaker: String?, val voiceIndex: Int)

    private val SPEAKER = Regex("^\\s*([^：:。！？\\n]{1,20})[：:]\\s*(.*)$")
    private val DASH = Regex("^\\s*[—–-]\\s*(.*)$")

    /** Detect the speaker name from a line, or null for narration. */
    fun speakerOf(line: String): String? {
        SPEAKER.find(line)?.let { return it.groupValues[1].trim().takeIf { it.isNotEmpty() } }
        if (DASH.containsMatchIn(line)) return "" // anonymous dialogue — its own role
        return null
    }

    /**
     * Assign a voice index to each line. Narration keeps the base voice (index
     * [baseIndex]); each distinct speaker is assigned the next voice in the pool
     * (round-robin), cached by speaker name.
     */
    fun assign(
        lines: List<String>,
        voicePoolSize: Int,
        baseIndex: Int = 0,
    ): List<RoleLine> {
        require(voicePoolSize > 0) { "voicePoolSize must be > 0" }
        val pool = if (voicePoolSize == 1) 1 else voicePoolSize
        val speakerToIndex = LinkedHashMap<String, Int>()
        var next = if (baseIndex % pool == 0) 1 % pool else baseIndex % pool
        return lines.map { line ->
            val speaker = speakerOf(line)
            if (speaker == null) {
                RoleLine(line, null, baseIndex % pool)
            } else {
                val index = speakerToIndex.getOrPut(speaker) {
                    val assigned = if (pool == 1) 0 else next
                    if (pool > 1) next = (next + 1) % pool
                    assigned
                }
                RoleLine(line, speaker, index)
            }
        }
    }
}
