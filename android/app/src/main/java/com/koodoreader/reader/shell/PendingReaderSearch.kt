package com.koodoreader.reader.shell

/**
 * One-shot search query handoff from detail/character pages into the reader's search panel.
 *
 * Optionally tagged with a `bookKey` so a query offered for book A is never
 * consumed by a different reader book B (especially PDF/comic tracks that do
 * not consume immediately). Untagged (`bookKey == null`) legacy offers remain
 * compatible with [pendingQuery] and can be consumed by the next ready reader.
 */
object PendingReaderSearch {

    private data class Item(val query: String, val bookKey: String?)

    private val lock = Any()

    @Volatile
    private var pending: Item? = null

    /** Legacy single-field view. Setting a non-null value offers an untagged query. */
    var pendingQuery: String?
        get() = synchronized(lock) { pending?.query }
        set(value) {
            if (value == null) clear() else offer(value, null)
        }

    fun offer(query: String, bookKey: String? = null) {
        synchronized(lock) {
            pending = Item(query, bookKey)
        }
    }

    /** Returns the matching query without consuming it; null when absent or for another book. */
    fun peekFor(bookKey: String?): String? = synchronized(lock) {
        val item = pending ?: return@synchronized null
        if (item.bookKey == null || item.bookKey == bookKey) item.query else null
    }

    /** Atomically consumes and returns only when the offer matches [bookKey] (or is untagged). */
    fun consumeFor(bookKey: String?): String? = synchronized(lock) {
        val item = pending ?: return@synchronized null
        if (item.bookKey != null && item.bookKey != bookKey) {
            null
        } else {
            pending = null
            item.query
        }
    }

    /** Legacy untagged consume (used by callers outside reader tracks). */
    fun consume(): String? = synchronized(lock) {
        val item = pending
        pending = null
        item?.query
    }

    fun clear() {
        synchronized(lock) { pending = null }
    }
}
