package com.koodoreader.core.importer

/**
 * The result of importing one book.
 *
 * [Success] carries the row that was written; [Failure] carries the internal
 * reason, which [toImportError] turns into the public [ImportError] the UI
 * shows.
 */
sealed interface ImportOutcome {
    data class Success(
        val record: BookRecord,
        val duplicate: Boolean,
        /** 同名覆盖导入：旧文件已被新文件替换，record 是更新后的行。 */
        val overwritten: Boolean = false,
    ) : ImportOutcome
    data class Failure(val reason: ImportFailure) : ImportOutcome
}

/**
 * Why an import failed, as the UI shows it.
 *
 * This is the **public** contract: every entry point reports one of these
 * values, so the UI never has to parse a message string or fall back to a bare
 * "import failed". The internal [ImportFailure] hierarchy stays finer-grained
 * (it carries the numbers a log line needs); [toImportError] is the single
 * place the two meet.
 *
 * Adding a value here is a UI-visible change: give it a user-facing string in
 * the app layer and a test in `ImportErrorTest`.
 */
enum class ImportError {
    /** Text bytes decode to nothing usable — unknown or broken encoding. */
    ENCODING_UNSUPPORTED,

    /** The container is truncated, not an archive, or structurally broken. */
    FILE_CORRUPTED,

    /** DRM-protected: the text records are encrypted and cannot be read. */
    DRM_ENCRYPTED,

    /** Not enough free space, or the file exceeds what this device can hold. */
    MEMORY_LIMIT,

    /** The SAF grant was revoked, or the source URI is no longer readable. */
    PERMISSION_LOST,

    /** The book opened but its table of contents could not be resolved. */
    BROKEN_TOC,

    /**
     * A format this build recognises but cannot read ([BookFormat.CBR],
     * [BookFormat.CHM]). Not in the specification's original six: without it
     * these files would be reported as corrupted, which is wrong and sends the
     * user looking for a problem that is not there.
     */
    FORMAT_NOT_SUPPORTED,

    /** The file is not a book format this app knows at all. */
    UNKNOWN_FORMAT,

    /** Anything not classified above (IO, unexpected exception). */
    UNKNOWN,
}

/** The internal, finer-grained failure reason. */
sealed interface ImportFailure {
    data class Unsupported(val reason: String, val format: BookFormat? = null) : ImportFailure
    data object Unknown : ImportFailure
    data class InsufficientSpace(val required: Long, val available: Long) : ImportFailure
    data class Io(val message: String) : ImportFailure

    /** DRM-protected book (MOBI/AZW `encryptionType != 0`). */
    data class DrmProtected(val encryptionType: Int) : ImportFailure

    /** Text bytes could not be decoded with any candidate charset. */
    data class EncodingUndecodable(val probed: List<String>) : ImportFailure

    /** Container is truncated / not an archive / structurally broken. */
    data class Corrupted(val detail: String) : ImportFailure

    /** The source URI could not be opened (revoked grant, deleted document). */
    data class PermissionLost(val detail: String) : ImportFailure

    /** Book opened, but its table of contents could not be resolved. */
    data class BrokenToc(val detail: String) : ImportFailure
}

/**
 * Collapse an internal [ImportFailure] into the public [ImportError].
 *
 * The `Io` case is where classification actually happens: a bare "IO error" is
 * useless to a user, so the message is inspected for the two shapes that
 * dominate real failures — a revoked SAF grant (→ [ImportError.PERMISSION_LOST])
 * and a truncated / unreadable container (→ [ImportError.FILE_CORRUPTED]).
 * Anything else stays [ImportError.UNKNOWN] rather than being guessed at.
 */
fun ImportFailure.toImportError(): ImportError = when (this) {
    is ImportFailure.Unsupported -> ImportError.FORMAT_NOT_SUPPORTED
    ImportFailure.Unknown -> ImportError.UNKNOWN_FORMAT
    is ImportFailure.InsufficientSpace -> ImportError.MEMORY_LIMIT
    is ImportFailure.DrmProtected -> ImportError.DRM_ENCRYPTED
    is ImportFailure.EncodingUndecodable -> ImportError.ENCODING_UNSUPPORTED
    is ImportFailure.Corrupted -> ImportError.FILE_CORRUPTED
    is ImportFailure.PermissionLost -> ImportError.PERMISSION_LOST
    is ImportFailure.BrokenToc -> ImportError.BROKEN_TOC
    is ImportFailure.Io -> classifyIo(message)
}

/**
 * `ImportFailure.Io` is the catch-all, so its message is the only signal left.
 *
 * The patterns below are the ones the pipeline itself produces or that the
 * platform surfaces verbatim. They are matched case-insensitively and only
 * decide between two outcomes; an unrecognised message is [ImportError.UNKNOWN],
 * never a guess.
 */
private fun classifyIo(message: String): ImportError {
    val text = message.lowercase()
    val permissionMarkers = listOf(
        "permission denied",
        "securityexception",
        "no persistable permission",
        "uri permission",
        "eacces",
        "cannot read",
        "stream missing",
    )
    if (permissionMarkers.any { it in text }) return ImportError.PERMISSION_LOST

    val corruptedMarkers = listOf(
        "not a readable",
        "unexpected end",
        "eofexception",
        "zipexception",
        "corrupt",
        "truncated",
        "invalid zip",
        "bad central directory",
    )
    if (corruptedMarkers.any { it in text }) return ImportError.FILE_CORRUPTED

    return ImportError.UNKNOWN
}
