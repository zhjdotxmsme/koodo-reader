package com.koodoreader.core.importer

import com.koodoreader.engine.mobi.DrmProtectedException
import com.koodoreader.engine.mobi.KoodoMobiException
import com.koodoreader.engine.mobi.MobiHeader
import com.koodoreader.engine.mobi.PalmDatabase
import com.koodoreader.engine.text.CharsetDetector
import java.io.File

/**
 * Pre-import diagnostics: the checks that turn "this file failed somehow" into a
 * typed [ImportFailure].
 *
 * Everything here runs on the file **after** it was copied into private storage,
 * so it never depends on a SAF grant that may already be gone.
 *
 * ## What each check costs
 *
 * | Check | Reads | When |
 * |---|---|---|
 * | [probeDrm] | MOBI record 0 (header only) | MOBI / AZW / AZW3 |
 * | [probeEncoding] | first 4 KiB | TXT / MD and other plain-text formats |
 * | [probeToc] | OPF + nav/NCX | EPUB |
 *
 * All three are best-effort: a probe that cannot decide returns null, and the
 * import continues. A probe only fails an import when it has *positive* evidence
 * of a problem — a book is never rejected because a check was inconclusive.
 */
object ImportDiagnostics {

    /** Bytes sampled for charset detection (the desktop's `CHUNK_SIZE`). */
    private const val PROBE_BYTES = 4096

    /**
     * Minimum charset confidence accepted for a plain-text book.
     *
     * [CharsetDetector] already falls back to UTF-8 below its own legacy bar; a
     * verdict at or above this is treated as a real decision. Lower confidences
     * mean the detector guessed, and a guessed charset produces mojibake that
     * the user cannot tell apart from a corrupt file — so it is reported as
     * [ImportFailure.EncodingUndecodable] instead of being imported as garbage.
     */
    const val MIN_TEXT_CONFIDENCE = 0.45

    /** Formats whose body is plain text and therefore charset-sensitive. */
    private val TEXT_FORMATS = setOf(
        BookFormat.TXT,
        BookFormat.MD,
        BookFormat.XML,
        BookFormat.HTM,
        BookFormat.HTML,
        BookFormat.XHTML,
        BookFormat.MHTML,
        BookFormat.FB2,
    )

    /**
     * Whether [format] needs a charset decision before it can be read.
     */
    fun needsEncodingProbe(format: BookFormat): Boolean = format in TEXT_FORMATS

    /**
     * DRM check for MOBI-family containers.
     *
     * Reads only the PalmDB header and MOBI record 0 — the same bytes
     * [com.koodoreader.engine.mobi.MobiParser] needs for its first two steps —
     * so a 30 MB encrypted book is refused without decompressing anything.
     *
     * @return [ImportFailure.DrmProtected] when the header says the text records
     *   are encrypted, or null when the book is readable / undecidable.
     */
    fun probeDrm(file: File): ImportFailure? {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return probeDrmBytes(bytes)
    }

    /** In-memory variant of [probeDrm]. */
    fun probeDrmBytes(bytes: ByteArray): ImportFailure? {
        return try {
            val db = PalmDatabase.read(bytes)
            if (db.recordCount < 1) {
                null
            } else {
                val header = MobiHeader.read(db.records[0].bytes())
                if (header.isEncrypted) ImportFailure.DrmProtected(header.encryptionType) else null
            }
        } catch (_: DrmProtectedException) {
            // Defensive: the typed exception is thrown by MobiParser, not by the
            // header read above, but a future refactor must not turn a DRM verdict
            // into a generic failure.
            ImportFailure.DrmProtected(0)
        } catch (_: KoodoMobiException) {
            // Malformed container, unsupported compression, … — not a DRM verdict.
            // Let the normal parse path report it.
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Charset check for plain-text books.
     *
     * ## Why this does not refuse the import
     *
     * The desktop falls back to UTF-8 when the detector is not sure
     * (`detectedCharset || "utf8"`), and it imports the book anyway. Refusing
     * here would be *worse* than the desktop: a short Chinese file has fewer
     * than the 20 double-byte pairs the detector needs, so it falls back to
     * UTF-8 with low confidence — and refusing would lose a perfectly
     * readable book over a statistical wobble.
     *
     * So a low-confidence verdict is reported as a **warning** through
     * [probeEncodingWarning], and the reader's own charset handling (which
     * re-detects per chapter) handles the mojibake if there is any.
     *
     * @return [ImportFailure.EncodingUndecodable] only when the bytes cannot
     *   be decoded by *any* candidate — which is a genuinely broken file, not
     *   an uncertain one.
     */
    fun probeEncoding(file: File): ImportFailure? {
        val sample = runCatching {
            file.inputStream().use { it.readNBytes(PROBE_BYTES) }
        }.getOrNull() ?: return null
        return probeEncodingBytes(sample)
    }

    /** In-memory variant of [probeEncoding]. */
    fun probeEncodingBytes(sample: ByteArray): ImportFailure? {
        if (sample.isEmpty()) return null // empty file: nothing to decode, not an error
        val guess = CharsetDetector.detect(sample, PROBE_BYTES)
        if (guess.confidence >= MIN_TEXT_CONFIDENCE) return null
        // Only a *decisive* failure is a failure: the detector found no
        // candidate at all. An uncertain verdict (low confidence, but a
        // plausible charset) is a warning, not a rejection.
        val undecodable = guess.reasons.any { it.contains("no legacy encoding cleared the bar") }
        return if (undecodable) ImportFailure.EncodingUndecodable(listOf(guess.charset)) else null
    }

    /**
     * The warning a low-confidence charset verdict produces.
     *
     * Carried alongside the book so the reader can re-detect the charset per
     * chapter and so the UI can say "this book's encoding was guessed".
     */
    fun probeEncodingWarning(file: File): ImportFailure.EncodingUndecodable? {
        val sample = runCatching {
            file.inputStream().use { it.readNBytes(PROBE_BYTES) }
        }.getOrNull() ?: return null
        return probeEncodingWarningBytes(sample)
    }

    /** In-memory variant of [probeEncodingWarning]. */
    fun probeEncodingWarningBytes(sample: ByteArray): ImportFailure.EncodingUndecodable? {
        if (sample.isEmpty()) return null
        val guess = CharsetDetector.detect(sample, PROBE_BYTES)
        if (guess.confidence >= MIN_TEXT_CONFIDENCE) return null
        return ImportFailure.EncodingUndecodable(listOf(guess.charset))
    }

    /**
     * Table-of-contents check for EPUB.
     *
     * An EPUB whose spine resolves but whose TOC does not is still readable —
     * the reader falls back to file-name chapter labels — so this is reported as
     * a *warning* by [probeToc], and only becomes a failure when the caller
     * decides the book is unusable (see [ImportPipeline]).
     *
     * @return [ImportFailure.BrokenToc] when the package opened but no TOC entry
     *   could be resolved, or null when the TOC is fine or the package could not
     *   be opened at all (that is a different failure).
     */
    fun probeToc(file: File): ImportFailure? = try {
        EpubSpine.open(file).use { spine ->
            val entries = EpubToc.parse(spine)
            if (entries.isEmpty()) {
                ImportFailure.BrokenToc("no nav/NCX entries resolved for ${spine.opfHref}")
            } else {
                null
            }
        }
    } catch (e: Exception) {
        // Not an EPUB we can open: the corrupt-container path reports this.
        null
    }

    /**
     * Structural check: can this container be opened at all?
     *
     * Distinguishes "the file is not what its extension claims" from "the file
     * is fine but this build cannot read it".
     */
    fun probeCorrupted(file: File, format: BookFormat): ImportFailure? = when (format) {
        BookFormat.EPUB -> probeArchive(file, "EPUB")
        BookFormat.CBZ -> probeArchive(file, "CBZ")
        BookFormat.DOCX -> probeArchive(file, "DOCX")
        BookFormat.PDF -> probePdf(file)
        else -> null
    }

    private fun probeArchive(file: File, label: String): ImportFailure? = try {
        com.koodoreader.core.archive.ZipArchives.open(file).use { /* open is the check */ }
        null
    } catch (e: Exception) {
        ImportFailure.Corrupted("not a readable $label archive: ${e.message?.take(120) ?: "open failed"}")
    }

    private fun probePdf(file: File): ImportFailure? {
        val header = runCatching {
            file.inputStream().use { it.readNBytes(5) }
        }.getOrNull() ?: return ImportFailure.Corrupted("PDF unreadable")
        val magic = String(header, Charsets.US_ASCII)
        return if (magic == "%PDF-") null else ImportFailure.Corrupted("missing %PDF- header")
    }
}
