package com.koodoreader.engine.mobi

/**
 * Native MOBI / AZW / AZW3 parser (P4, pure JVM).
 *
 * Pipeline:
 * 1. [PalmDatabase] slices the PDB container (78-byte header, 8-byte record
 *    entries — the u32 uniqueID is skipped — and an EOF sentinel for the last
 *    record).
 * 2. [MobiHeader] reads the MOBI header out of record 0 (text encoding,
 *    compression, DRM, first image/non-book records, EXTH flag, KF8 boundary).
 *    A hybrid MOBI6+KF8 file (EXTH 121) switches to the KF8 header at the
 *    boundary record; every later record index is relative to that base.
 * 3. [Exth] reads the metadata block (title/author/publisher/…, cover offset,
 *    KF8 boundary).
 * 4. Text records are decompressed with PalmDOC or HUFF/CDIC and concatenated,
 *    then decoded once with the header charset (decoding per record would corrupt
 *    UTF-8 sequences that straddle a record boundary). Per-record trailing
 *    entries (MOBI `trailingFlags`) are stripped before decompression.
 * 5. KF8 books split the stream into flows via the FDST table: HTML flows are
 *    the reading content ([MobiBook.contentHtml]); CSS flows become
 *    [MobiBook.stylesheets]; `FONT` records are decoded into [MobiBook.fonts].
 * 6. Image records are sniffed from magic bytes ([ImageSniffer]) and the cover is
 *    resolved from EXTH 201 (falling back to the first image).
 *
 * Degradation contract: [parse] returns `null` on any structural surprise and
 * never throws, so a bad book cannot crash the import/reader pipeline; use
 * [parseOrThrow] to surface the typed [KoodoMobiException] subclasses instead.
 *
 * DRM-protected text (`encryptionType != 0`) is refused with a typed error
 * whose [DrmProtectedException.errorCode] is `ENCRYPTED`.
 */
object MobiParser {

    /** Parses [file]; returns `null` for anything unreadable. */
    fun parse(file: java.io.File): MobiBook? = parse(file.readBytes())

    /**
     * Parses an in-memory MOBI; returns `null` instead of throwing for every
     * failure (unreadable container, DRM, unsupported compression, …).
     */
    fun parse(bytes: ByteArray): MobiBook? = try {
        parseStrict(bytes)
    } catch (_: KoodoMobiException) {
        null
    }

    /** Like [parse] but lets the typed exceptions escape. */
    fun parseOrThrow(bytes: ByteArray): MobiBook = parseStrict(bytes)

    fun parseOrThrow(file: java.io.File): MobiBook = parseStrict(file.readBytes())

    private fun parseStrict(bytes: ByteArray): MobiBook {
        val db = PalmDatabase.read(bytes)
        if (db.recordCount < 1) {
            throw MalformedMobiException("MobiCapture: no records in PalmDB")
        }
        // Small record; one explicit copy serves the header + EXTH readers.
        var record0 = db.records[0].bytes()
        var header = MobiHeader.read(record0)
        var exth = Exth.read(record0, header.exthStart, header.exthEnd, header.charset)

        // DRM: the text records are encrypted, refuse explicitly instead of
        // emitting garbage.
        if (header.isEncrypted) {
            throw DrmProtectedException(header.encryptionType)
        }

        // Hybrid MOBI6 + KF8 file (EXTH 121 boundary): the KF8 half is the
        // better reading experience (CSS, fonts, proper flows). Follows
        // foliate/KindleUnpack: switch to the header at the boundary record
        // and make every record index relative to it.
        if (header.fileVersion < 8) {
            val boundary = exth?.int(ExthType.KF8_BOUNDARY)
            if (boundary != null && boundary in 1 until db.recordCount) {
                val candidate = db.records[boundary].bytes()
                val kf8Header = runCatching { MobiHeader.read(candidate, kf8Base = boundary) }
                    .getOrNull()
                if (kf8Header != null && kf8Header.fileVersion >= 8) {
                    if (kf8Header.isEncrypted) {
                        throw DrmProtectedException(kf8Header.encryptionType)
                    }
                    record0 = candidate
                    header = kf8Header
                    exth = Exth.read(
                        candidate,
                        kf8Header.exthStart,
                        kf8Header.exthEnd,
                        kf8Header.charset,
                    ) ?: exth
                }
            }
        }

        val metadata = readMetadata(db, record0, header, exth)

        val decoded = readText(db, header, bytes.size)
        val text = decoded.text

        val resources = extractResources(db, header)
        val cover = resolveCover(resources, header, exth)
        val fonts = extractFonts(db, header)

        // KF8: split the raw text stream into flows using the FDST table.
        // HTML flows are the reading content; CSS flows become the external
        // stylesheet list. MOBI6 has no FDST: content == text.
        val flows = readKf8Flows(db, header, decoded)
        val htmlFlows = flows.filter { it.isHtml }
        val cssFlows = flows.filterNot { it.isHtml }
        val contentHtml = if (htmlFlows.isNotEmpty()) {
            htmlFlows.joinToString("\n") { it.text }
        } else {
            text
        }

        // Maps a byte offset in the raw text stream to a character offset in
        // `contentHtml`: find the flow containing it, then sum the character
        // lengths of the preceding HTML flows (the join separator counts).
        val contentOffsetOf: (Int) -> Int = if (htmlFlows.isEmpty()) {
            { byteOffset -> decoded.offsets.charOffsetOf(byteOffset) }
        } else {
            val charStarts = IntArray(htmlFlows.size)
            var acc = 0
            for (i in htmlFlows.indices) {
                charStarts[i] = acc
                acc += htmlFlows[i].text.length
                if (i < htmlFlows.lastIndex) acc += 1 // joinToString("\n")
            }
            val totalChars = acc
            { byteOffset ->
                var flowIndex = 0
                for (i in htmlFlows.indices) {
                    if (htmlFlows[i].start <= byteOffset) flowIndex = i
                }
                val flow = htmlFlows[flowIndex]
                val within = flow.offsets.charOffsetOf(byteOffset - flow.start).coerceAtLeast(0)
                (charStarts[flowIndex] + within).coerceAtMost(totalChars)
            }
        }

        return MobiBook(
            metadata = metadata,
            text = text,
            resources = resources,
            cover = cover,
            compression = header.compression,
            encoding = header.encodingName,
            pdbName = db.name,
            kf8 = metadata.kf8,
            // The directory is read from the reading content: a MOBI stores
            // its anchors there, and the byte offsets they carry have to be
            // converted into character offsets.
            toc = MobiToc.parse(contentHtml, byteToChar = contentOffsetOf),
            stylesheets = cssFlows.map { it.text },
            fonts = fonts,
            contentHtml = contentHtml,
        )
    }

    // ---- metadata ----------------------------------------------------------

    private fun readMetadata(
        db: PalmDatabase,
        record0: ByteArray,
        header: MobiHeader,
        exth: Exth?,
    ): MobiMetadata {
        val title = exth?.text(ExthType.TITLE)
            ?: header.let { readFullName(record0, it) }
            ?: db.name.takeIf { it.isNotBlank() }

        // KF8 detection: EXTH 121 / the boundary record field in the header is
        // authoritative; a `BOUNDARY` record is the backup signal kindlegen and
        // calibre write for hybrid MOBI6+KF8 files. Only when neither field
        // exists does the KF8 file version (>= 8) stand in for it.
        val kf8Boundary = exth?.int(ExthType.KF8_BOUNDARY)
        val kf8 = header.declaresKf8Boundary ||
            (kf8Boundary ?: 0) > 0 ||
            hasBoundaryRecord(db, header) ||
            (exth?.first(ExthType.KF8_BOUNDARY) == null && header.fileVersion >= 8)

        return MobiMetadata(
            title = title,
            authors = exth?.texts(ExthType.AUTHOR) ?: emptyList(),
            publisher = exth?.text(ExthType.PUBLISHER),
            description = exth?.text(ExthType.DESCRIPTION),
            isbn = exth?.text(ExthType.ISBN),
            subjects = exth?.texts(ExthType.SUBJECT) ?: emptyList(),
            date = exth?.text(ExthType.PUBLISHING_DATE),
            contributor = exth?.text(ExthType.CONTRIBUTOR),
            language = exth?.text(ExthType.LANGUAGE),
            coverOffset = exth?.int(ExthType.COVER_OFFSET),
            thumbnailOffset = exth?.int(ExthType.THUMBNAIL_OFFSET),
            kf8Boundary = kf8Boundary,
            kf8 = kf8,
            rights = exth?.text(ExthType.RIGHTS),
            asin = exth?.text(ExthType.ASIN),
            fixedLayout = exth?.text(ExthType.FIXED_LAYOUT)?.equals("true", ignoreCase = true) == true,
            pageProgressionDirection = exth?.text(ExthType.PAGE_PROGRESSION)?.lowercase(),
        )
    }

    /**
     * The MOBI6 "full name" is a length-prefixed string inside record 0, used as
     * a title fallback when the file has no EXTH 503.
     */
    private fun readFullName(record0: ByteArray, header: MobiHeader): String? {
        val offset = header.fullNameOffset
        if (offset <= 0 || offset >= record0.size) return null
        val r = ByteReader(record0, offset, record0.size)
        val declared = r.u8(0)
        val declaredLength = if (declared and 0x80 != 0) {
            ((declared and 0x7F) shl 8) or r.u8(1)
        } else {
            declared
        }
        val available = minOf(declaredLength, r.length - 1)
        if (available <= 0) return null
        return r.decode(1, available, header.charset).trim().takeIf { it.isNotEmpty() }
    }

    /** A standalone `BOUNDARY` record splits MOBI6 and KF8 content in a hybrid. */
    private fun hasBoundaryRecord(db: PalmDatabase, header: MobiHeader): Boolean {
        val from = (header.kf8Base + header.firstNonBookIndex).coerceAtLeast(1)
        var i = from
        while (i < db.recordCount) {
            val rec = db.records[i]
            if (rec.size in 8..64 && rec.asciiAt(0, 8) == MobiHeader.BOUNDARY_MARKER) {
                return true
            }
            i++
        }
        return false
    }

    // ---- text --------------------------------------------------------------

    private fun readText(db: PalmDatabase, header: MobiHeader, sizeBound: Int): TextWithOffsets {
        val base = header.kf8Base
        val huffCdicDecompressor: ((ByteArray) -> ByteArray)? = if (header.isHuffCdic) {
            val first = base + header.huffcdicIndex
            val count = header.numHuffcdicRecords
            val end = first.toLong() + count.toLong()
            if (header.huffcdicIndex < 0 || count < 0 || end > db.recordCount) {
                throw MalformedMobiException("MobiCapture: HUFF/CDIC records are outside the PalmDB")
            }
            val decoder = HuffCdicDecoder(db.records.subList(first, end.toInt()).map { it.bytes() })
            ({ data -> decoder.decompress(data) })
        } else null
        val (first, lastExclusive) = textRecordRange(db.recordCount, header)
        if (first >= lastExclusive) {
            throw MalformedMobiException(
                "MobiCapture: no text records (first=$first, last=$lastExclusive, " +
                    "records=${db.recordCount})"
            )
        }

        // The header's `textLength` states how much text the book holds. Records
        // are decoded strictly first; a record whose trailing index data parses
        // as garbage instead falls back to a bounded, lenient decode (see
        // [decodeRecord]) — that is what lets real calibre/kindlegen files, whose
        // trailers are not valid opcode streams, still be read while genuinely
        // damaged records are still rejected.
        //
        // The output buffer is preallocated from the declared length and the
        // chunks are copied into it as they decode, so the peak holds ONE text
        // buffer instead of a chunk list plus a concatenation copy of it.
        val declared = header.textLength ?: Int.MAX_VALUE
        var raw = ByteArray(initialCapacity(declared, sizeBound))
        var total = 0
        var i = first
        while (i < lastExclusive && total < declared) {
            val decoded = decodeRecord(
                db.records[i], header.compression, declared - total, huffCdicDecompressor,
                header.trailingFlags,
            )
            if (total + decoded.size > raw.size) {
                var capacity = raw.size
                while (capacity < total + decoded.size) capacity *= 2
                raw = raw.copyOf(capacity)
            }
            decoded.copyInto(raw, total)
            total += decoded.size
            i++
        }
        if (declared != Int.MAX_VALUE && total < declared / MIN_TEXT_COVERAGE_DIVISOR) {
            throw MalformedMobiException(
                "MobiCapture: text region produced $total of $declared declared bytes"
            )
        }

        val trimmedRaw = if (total == raw.size) raw else raw.copyOf(total)
        // Decoding happens once for the whole book: a UTF-8 sequence may straddle
        // a record boundary and would corrupt if each record were decoded alone.
        val text = String(trimmedRaw, header.charset)
        // Leading NUL padding is never meaningful content.
        val trimmed = text.trimStart('\u0000')
        return TextWithOffsets(
            text = trimmed,
            // The NULs that were trimmed sat in front of every character, so
            // the character offsets shift by exactly that many.
            offsets = ByteToCharOffsets(trimmedRaw, header.charset, trimmedStart = text.length - trimmed.length),
            raw = trimmedRaw,
        )
    }

    /**
     * The initial text-buffer capacity: the declared text length when the
     * header provides one (the usual case — the buffer then never grows),
     * bounded by [sizeBound] × 16 so a corrupt oversized declaration cannot
     * preallocate half a gigabyte for a 2 MB book; a 64 KiB starting point
     * when there is no usable declaration.
     */
    private fun initialCapacity(declared: Int, sizeBound: Int): Int {
        if (declared == Int.MAX_VALUE || declared <= 0) return 64 * 1024
        val fromFile = sizeBound.toLong() * 16
        val bounded = minOf(declared.toLong(), fromFile).toInt()
        return bounded.coerceIn(64 * 1024, MAX_ALLOCATED_BYTES)
    }

    /** A sane ceiling: a declared length beyond it is garbage, not a book. */
    private const val MAX_ALLOCATED_BYTES = 512 * 1024 * 1024

    /**
     * Decodes one text record.
     *
     * The strict decode is preferred because it is exact. Records written by
     * calibre/kindlegen may be followed by index bytes that the decompressor
     * reads as opcodes, so a strict failure falls back to a bounded, lenient
     * decode which keeps the valid prefix up to `remaining` bytes.
     *
     * `trailingFlags` (MOBI header offset 240) describes per-record trailing
     * entries that sit after the compressed payload and are stripped first.
     */
    private fun decodeRecord(
        record: com.koodoreader.engine.mobi.Record,
        compression: Int,
        remaining: Int,
        huffCdicDecompressor: ((ByteArray) -> ByteArray)?,
        trailingFlags: Int = 0,
    ): ByteArray {
        if (remaining <= 0) return ByteArray(0)
        val stripped: ByteArray? = if (trailingFlags != 0) {
            PalmDoc.stripTrailingEntries(record.bytes(), trailingFlags)
        } else null
        return when (compression) {
            MobiCompression.NONE -> {
                // Uncompressed records are padded to the record size with NULs;
                // the payload is sliced straight off the view, no copy first.
                val bytes = stripped ?: record.bytes()
                var payload = bytes.size
                while (payload > 0 && bytes[payload - 1] == 0.toByte()) payload--
                bytes.copyOf(minOf(payload, remaining))
            }

            MobiCompression.PALMDOC -> {
                val decoded = if (stripped != null) {
                    runCatching { PalmDoc.decompress(stripped) }
                        .getOrElse { PalmDoc.decompressAtMost(stripped, remaining) }
                } else {
                    // Fast path decompresses straight from the container view;
                    // the lenient fallback (corrupt trailers) copies first — it
                    // is the exception, not the rule.
                    val payload = PalmDoc.payloadSize(record)
                    val strict = runCatching {
                        PalmDoc.decompress(record.data, record.start, payload)
                    }
                    strict.getOrElse { PalmDoc.decompressAtMost(record.bytes(), remaining) }
                }
                if (decoded.size <= remaining) decoded else decoded.copyOf(remaining)
            }

            MobiCompression.HUFF_CDIC -> huffCdicDecompressor!!(stripped ?: record.bytes())
                .let { if (it.size <= remaining) it else it.copyOf(remaining) }

            else -> throw UnsupportedCompressionException(compression)
        }
    }

    /**
     * Text records are `[base + 1, base + textRecordCount)` clamped by
     * `base + firstNonBookIndex` when that is a usable bound; record 0 (or the
     * KF8 boundary record at `kf8Base`) is the header.
     */
    private fun textRecordRange(recordCount: Int, header: MobiHeader): Pair<Int, Int> {
        val base = header.kf8Base
        val first = base + 1
        val byCount = header.textRecordCount?.let { first + it }
        val nonBook = base + header.firstNonBookIndex
        val byNonBook = nonBook.takeIf { it in (first + 1)..recordCount }
        val last = minOf(byNonBook ?: recordCount, byCount ?: recordCount, recordCount)
        return first to last
    }

    // ---- resources ---------------------------------------------------------

    /**
     * Image records start at `firstImageRecord` (a direct record index in every
     * calibre/kindlegen file inspected) and run to `firstNonBookIndex` when that
     * boundary is usable, otherwise to EOF. Non-image records (FLIS/FCIS/FDST/
     * DATP/…) in the window are skipped, not reported as resources.
     */
    private fun extractResources(db: PalmDatabase, header: MobiHeader): List<MobiResource> {
        val first = header.kf8Base + header.firstImageRecord
        if (header.firstImageRecord <= 0 || first >= db.recordCount) return emptyList()
        val nonBook = header.kf8Base + header.firstNonBookIndex
        val lastExclusive = if (nonBook in (first + 1)..db.recordCount) nonBook else db.recordCount

        val out = ArrayList<MobiResource>()
        var i = first
        while (i < lastExclusive) {
            val record = db.records[i]
            val mediaType = ImageSniffer.mediaType(record)
            if (mediaType != null) {
                // Only real image records are materialised; FLIS/FCIS/FDST
                // neighbours stay views and cost nothing.
                out.add(MobiResource(i, mediaType, record.bytes()))
            }
            i++
        }
        return out
    }

    /**
     * Decode KF8 `FONT` records (embedded fonts). They live in the resource
     * area (`firstImageRecord` onwards); MOBI6 books have none (magic check
     * skips everything that is not `FONT`).
     */
    private fun extractFonts(db: PalmDatabase, header: MobiHeader): List<MobiFont> {
        val first = header.kf8Base + header.firstImageRecord
        if (header.firstImageRecord <= 0 || first >= db.recordCount) return emptyList()
        val nonBook = header.kf8Base + header.firstNonBookIndex
        val lastExclusive = if (nonBook in (first + 1)..db.recordCount) nonBook else db.recordCount
        val out = ArrayList<MobiFont>()
        var i = first
        while (i < lastExclusive) {
            val record = db.records[i]
            if (record.size >= 4 && record.asciiAt(0, 4) == "FONT") {
                val decoded = MobiFontDecoder.decode(record)
                if (decoded != null) {
                    out.add(MobiFont(i, MobiFontDecoder.mediaType(decoded), decoded))
                }
            }
            i++
        }
        return out
    }

    /**
     * One KF8 flow from the FDST table. [start] / [end] are byte offsets into
     * the decompressed raw text stream.
     */
    private class Kf8Flow(
        val start: Int,
        val end: Int,
        val text: String,
        val isHtml: Boolean,
        val offsets: ByteToCharOffsets,
    )

    /**
     * Split the KF8 text stream into flows using the FDST record
     * (`"FDST" | len | count | count × (u32 start, u32 end)`).
     *
     * Flow 0 (and any flow whose payload starts like markup) is reading
     * content; the others are CSS flows referenced by `kindle:flow:NNNN` from
     * the HTML `<link>` tags. Returns an empty list for MOBI6 / broken FDST.
     */
    private fun readKf8Flows(
        db: PalmDatabase,
        header: MobiHeader,
        decoded: TextWithOffsets,
    ): List<Kf8Flow> {
        val fdstRel = header.fdstRecord ?: return emptyList()
        val index = header.kf8Base + fdstRel
        if (index <= 0 || index >= db.recordCount) return emptyList()
        val record = db.records[index]
        if (record.size < 12 || record.asciiAt(0, 4) != "FDST") return emptyList()
        val count = record.u32At(8)
        if (count <= 0 || count > 4096 || 12L + count.toLong() * 8 > record.size) return emptyList()
        val raw = decoded.raw
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<Kf8Flow>(count)
        for (i in 0 until count) {
            val field = 12 + i * 8
            val start = record.u32At(field).coerceIn(0, raw.size)
            val end = record.u32At(field + 4).coerceIn(start, raw.size)
            val slice = raw.copyOfRange(start, end)
            val text = String(slice, header.charset).trimStart('\u0000')
            val trimmed = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            val isHtml = trimmed.startsWith("<") ||
                trimmed.contains("<html", ignoreCase = true) ||
                trimmed.contains("<!doctype", ignoreCase = true)
            out.add(
                Kf8Flow(
                    start = start,
                    end = end,
                    text = text,
                    isHtml = isHtml,
                    offsets = ByteToCharOffsets(slice, header.charset, trimmedStart = 0),
                )
            )
        }
        return out
    }

    /**
     * Cover resolution, in order of authority:
     * 1. EXTH 201 (offset relative to the first image record);
     * 2. EXTH 202 (thumbnail) when 201 is missing/broken;
     * 3. the first image record in the file.
     */
    private fun resolveCover(
        resources: List<MobiResource>,
        header: MobiHeader,
        exth: Exth?,
    ): ByteArray? {
        val base = header.kf8Base + header.firstImageRecord
        val coverOffset = exth?.int(ExthType.COVER_OFFSET)
        val thumbnailOffset = exth?.int(ExthType.THUMBNAIL_OFFSET)

        if (header.firstImageRecord > 0 && coverOffset != null && coverOffset >= 0) {
            byIndex(resources, base + coverOffset)?.let { return it }
        }
        if (header.firstImageRecord > 0 && thumbnailOffset != null && thumbnailOffset >= 0) {
            byIndex(resources, base + thumbnailOffset)?.let { return it }
        }
        return resources.firstOrNull()?.data
    }

    private fun byIndex(resources: List<MobiResource>, index: Int): ByteArray? =
        resources.firstOrNull { it.index == index }?.data

    private fun Record.u32At(offset: Int): Int {
        if (offset < 0 || offset + 4 > size) return 0
        return ((byteAt(offset).toInt() and 0xFF) shl 24) or
            ((byteAt(offset + 1).toInt() and 0xFF) shl 16) or
            ((byteAt(offset + 2).toInt() and 0xFF) shl 8) or
            (byteAt(offset + 3).toInt() and 0xFF)
    }

    /**
     * How far short of `textLength` the decoded text may fall before the book is
     * considered corrupt (record trailers are occasionally unavoidable losses).
     */
    private const val MIN_TEXT_COVERAGE_DIVISOR = 2
}
