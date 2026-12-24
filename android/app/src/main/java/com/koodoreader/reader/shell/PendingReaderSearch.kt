package com.koodoreader.reader.shell

/** One-shot search query handoff from detail/character pages into the reader's search panel. */
object PendingReaderSearch {
    @Volatile
    var pendingQuery: String? = null

    fun consume(): String? {
        val q = pendingQuery
        pendingQuery = null
        return q
    }
}
