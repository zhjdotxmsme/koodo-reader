package com.koodoreader.reader.shell

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * 基于**原 EPUB zip 基底**的章节保真替换 / 拆章写出器（纯 JVM，无 Android 依赖，可直接 JVM 单测）。
 *
 * 保真原则：
 *  - `mimetype` 永远是第一个 entry 且 `ZipEntry.STORED`（预写 size / compressedSize / crc）。
 *  - 未修改章节 XHTML、图片、CSS、字体、封面、`META-INF` 下文件等一律**原样字节复制**，
 *    绝不经过 `HtmlFlattener` 或 `EpubWriter` 重排，目录层级与 spine 顺序保持原样。
 *  - 被编辑章的第 1 段写回**原 entry 路径**（OPF manifest `href` 不变，章内相对路径图片照旧有效）；
 *    拆出的第 2..N 段写在**原路径同目录**的新 entry（`ch1__part2.xhtml` 等唯一名），
 *    并在 OPF `manifest`、`spine`、`nav.xhtml`、`toc.ncx` 的对应原章节位置后插入同级条目。
 *  - 替换目标在原书 spine 找不到、目标 zip entry 缺失或任一新章正文为空时**抛出异常中止**，
 *    绝不静默写空章或丢章。
 */
object EpubZipEditor {

    private const val DC_NS = "http://purl.org/dc/elements/1.1/"
    private const val XHTML_NS = "http://www.w3.org/1999/xhtml"

    /** 原书一个章节的定位信息。 */
    data class ChapterTarget(
        val chapterId: String,
        val originalHref: String,
        val title: String = "",
    )

    /** 编辑后的一章输出（标题 + 纯文本正文）。 */
    data class NewChapter(
        val title: String,
        val bodyText: String,
        val sourceChapterId: String? = null,
    )

    /** 针对某一个原书章节的替换编辑（`newChapters` 1 段为替换，N 段为拆章）。 */
    data class ChapterEdit(
        val chapterId: String? = null,
        val originalHref: String? = null,
        val newChapters: List<NewChapter>,
    )

    private data class SpineEntry(
        val spineListIndex: Int,
        val linearOrder: Int,
        val idref: String,
        val zipHref: String,
        val itemEl: Element,
        val itemrefEl: Element,
    ) {
        val chapterId: String get() = if (idref.isNotBlank()) "idref:$idref" else "spine:$linearOrder"
    }

    private class SplitPlan(
        val spineEntry: SpineEntry,
        val partZipHrefs: List<String>,
        val partTitles: List<String>,
    )

    /**
     * 执行保真重打包，将结果写到 [outFile]。
     *
     * @param sourceEpub 原 EPUB（已解密的明文 zip 文件），只读不修改。
     * @param edits 用户实际修改/拆章的章节列表；不在其中的原书章节一律原字节保留。
     * @param targets 可选的原书章节列表上下文（用于把调用方的 `chapterId` 映射到 `originalHref`）。
     * @param newBookTitle 可选的新书名（非空时更新 OPF `dc:title`，用于导入为新书；不改原文件）。
     * @throws IllegalArgumentException 编辑目标不存在、重复编辑同一章、或新章内容为空。
     * @throws IOException 原 EPUB/OPF/目标章节读取或写出失败。
     */
    @JvmStatic
    @JvmOverloads
    fun repack(
        sourceEpub: File,
        outFile: File,
        edits: List<ChapterEdit>,
        targets: List<ChapterTarget> = emptyList(),
        newBookTitle: String? = null,
    ): File {
        require(sourceEpub.isFile) { "EPUB source file not found: ${sourceEpub.path}" }

        val zip = ZipFile(sourceEpub)
        try {
            val originalNames = LinkedHashSet<String>()
            val originalEntries = ArrayList<ZipEntry>()
            val enumEntries = zip.entries()
            while (enumEntries.hasMoreElements()) {
                val entry = enumEntries.nextElement()
                if (originalNames.add(entry.name)) originalEntries.add(entry)
            }

            // 1. container.xml -> OPF path -> manifest / spine
            val containerBytes = readEntryBytes(zip, "META-INF/container.xml")
            val opfPath = if (containerBytes != null) {
                val containerDoc = parseXml(containerBytes)
                elementsByLocalName(containerDoc.documentElement, "rootfile")
                    .firstNotNullOfOrNull { el -> el.getAttribute("full-path").takeIf { p -> p.isNotBlank() } }
                    ?.let { normalizeZipPath(it) }
                    ?: fallbackOpfPath(originalNames)
            } else {
                fallbackOpfPath(originalNames)
            }
            val opfDir = opfPath.substringBeforeLast('/', "")

            val opfBytes = readEntryBytes(zip, opfPath)
                ?: throw IOException("OPF entry missing in EPUB: $opfPath")
            val opfDoc = parseXml(opfBytes)
            val opfRoot = opfDoc.documentElement
                ?: throw IOException("OPF has no document element: $opfPath")
            val manifestEl = firstElementByLocalName(opfRoot, "manifest")
                ?: throw IOException("OPF without <manifest>")
            val spineEl = firstElementByLocalName(opfRoot, "spine")
                ?: throw IOException("OPF without <spine>")

            val manifestById = LinkedHashMap<String, Element>()
            val usedManifestIds = LinkedHashSet<String>()
            for (item in directChildElements(manifestEl, "item")) {
                val id = item.getAttribute("id")
                if (id.isNotBlank()) {
                    manifestById[id] = item
                    usedManifestIds.add(id)
                }
            }

            val spineEntries = ArrayList<SpineEntry>()
            var linearOrder = 0
            for (itemref in directChildElements(spineEl, "itemref")) {
                val idref = itemref.getAttribute("idref")
                val itemEl = manifestById[idref] ?: continue
                val zipHref = resolveZipHref(opfDir, itemEl.getAttribute("href"))
                val isLinear = !itemref.getAttribute("linear").equals("no", ignoreCase = true)
                spineEntries.add(
                    SpineEntry(
                        spineListIndex = spineEntries.size,
                        linearOrder = linearOrder,
                        idref = idref,
                        zipHref = zipHref,
                        itemEl = itemEl,
                        itemrefEl = itemref,
                    ),
                )
                if (isLinear) linearOrder++
            }
            require(spineEntries.isNotEmpty()) { "OPF spine has no manifest chapters: $opfPath" }

            // 2. Match every edit to exactly one original spine chapter (abort on missing).
            val editsBySpineIndex = LinkedHashMap<Int, ChapterEdit>()
            for (edit in edits) {
                require(edit.newChapters.isNotEmpty()) {
                    "Chapter edit for ${edit.chapterId ?: edit.originalHref} produced zero chapters; refusing to save"
                }
                for (nc in edit.newChapters) {
                    require(nc.bodyText.isNotBlank()) {
                        "Chapter part '${nc.title}' has blank body text; refusing to write an empty chapter"
                    }
                }
                val targetZipHref = resolveEditZipHref(edit, targets, opfDir, zip, spineEntries)
                val matchIndex = findSpineMatchIndex(edit, targetZipHref, spineEntries)
                    ?: throw IllegalArgumentException(
                        "Target chapter not found in original EPUB spine (chapterId=${edit.chapterId}, href=${edit.originalHref}); aborting save",
                    )
                val previous = editsBySpineIndex.put(matchIndex, edit)
                require(previous == null) {
                    "Duplicate edits target the same original chapter: ${spineEntries[matchIndex].zipHref}"
                }
            }

            val usedZipNames = LinkedHashSet<String>(originalNames)
            val language = readOpfLanguage(opfDoc, opfRoot)
            val modifiedEntries = LinkedHashMap<String, ByteArray>() // 覆盖已有 zip entry
            val addedEntries = LinkedHashMap<String, ByteArray>() // 拆出的全新 zip entry
            val splitPlans = ArrayList<SplitPlan>()

            for (spineEntry in spineEntries) {
                val edit = editsBySpineIndex[spineEntry.spineListIndex] ?: continue
                val partZipHrefs = ArrayList<String>()
                partZipHrefs.add(spineEntry.zipHref)
                for (k in 1 until edit.newChapters.size) {
                    val uniqueZip = uniqueSplitEntryPath(spineEntry.zipHref, k + 1, usedZipNames)
                    partZipHrefs.add(uniqueZip)
                    usedZipNames.add(uniqueZip)
                }

                // 读取原章节（替换目标 entry 必须存在，缺失即抛异常中止保存）。
                val originalChapterBytes = readEntryBytes(zip, spineEntry.zipHref)
                    ?: throw IOException("Original chapter zip entry missing: ${spineEntry.zipHref}")
                val headLinks = runCatching { extractHeadLinks(originalChapterBytes) }.getOrDefault(emptyList())

                val newManifestItems = ArrayList<Element>()
                val newItemrefs = ArrayList<Element>()
                val partTitles = ArrayList<String>()

                edit.newChapters.forEachIndexed { k, nc ->
                    partTitles.add(nc.title)
                    val xhtml = buildChapterXhtml(
                        title = nc.title,
                        bodyText = nc.bodyText,
                        language = language,
                        extraHeadLinks = headLinks,
                    ).toByteArray(Charsets.UTF_8)
                    if (k == 0) {
                        modifiedEntries[spineEntry.zipHref] = xhtml
                    } else {
                        addedEntries[partZipHrefs[k]] = xhtml
                        val newId = uniqueId(
                            "${spineEntry.idref.ifBlank { "chapter" }}_part${k + 1}",
                            usedManifestIds,
                        )
                        usedManifestIds.add(newId)
                        val itemEl = createSameNsElement(opfDoc, spineEntry.itemEl, "item")
                        itemEl.setAttribute("id", newId)
                        itemEl.setAttribute("href", relativeHref(opfDir, partZipHrefs[k]))
                        itemEl.setAttribute(
                            "media-type",
                            spineEntry.itemEl.getAttribute("media-type").ifBlank { "application/xhtml+xml" },
                        )
                        newManifestItems.add(itemEl)

                        val itemrefEl = createSameNsElement(opfDoc, spineEntry.itemrefEl, "itemref")
                        itemrefEl.setAttribute("idref", newId)
                        newItemrefs.add(itemrefEl)
                    }
                }

                // 原位插入（插入到同一 nextSibling 前保证第 2 段在第 3 段之前）。
                val manifestInsertBefore = spineEntry.itemEl.nextSibling
                for (itemEl in newManifestItems) {
                    manifestEl.insertBefore(itemEl, manifestInsertBefore)
                }
                val spineInsertBefore = spineEntry.itemrefEl.nextSibling
                for (itemrefEl in newItemrefs) {
                    spineEl.insertBefore(itemrefEl, spineInsertBefore)
                }

                splitPlans.add(SplitPlan(spineEntry, partZipHrefs, partTitles))
            }

            if (!newBookTitle.isNullOrBlank()) {
                val metadataEl = firstElementByLocalName(opfRoot, "metadata")
                if (metadataEl != null) {
                    val titleEl = directChildElements(metadataEl, "title").firstOrNull()
                    if (titleEl != null) {
                        titleEl.textContent = newBookTitle
                    } else {
                        val created = opfDoc.createElementNS(DC_NS, "dc:title")
                        created.textContent = newBookTitle
                        metadataEl.appendChild(created)
                    }
                }
            }

            modifiedEntries[opfPath] = serializeXml(opfDoc)

            // 3. 同步 nav.xhtml（存在 EPUB3 nav 且有拆章时插入新同级 <li>）。
            val navItemEl = findNavManifestItem(manifestById.values.toList())
            val navZipHref = navItemEl?.let { resolveZipHref(opfDir, it.getAttribute("href")) }
            if (navZipHref != null && splitPlans.any { it.partZipHrefs.size > 1 }) {
                val navBytes = readEntryBytes(zip, navZipHref)
                if (navBytes != null) {
                    runCatching {
                        updateNavXml(
                            navBytes,
                            navZipHref,
                            navZipHref.substringBeforeLast('/', ""),
                            splitPlans,
                        )
                    }
                        .getOrNull()
                        ?.let { modifiedEntries[navZipHref] = it }
                }
            }

            // 4. 同步 toc.ncx（存在 NCX 且有拆章时插入新同级 <navPoint>）。
            val ncxItemEl = manifestById.values.firstOrNull { item ->
                item.getAttribute("media-type").equals("application/x-dtbncx+xml", ignoreCase = true)
            } ?: manifestById.values.firstOrNull {
                it.getAttribute("href").endsWith(".ncx", ignoreCase = true)
            }
            val ncxZipHref = ncxItemEl?.let { resolveZipHref(opfDir, it.getAttribute("href")) }
            if (ncxZipHref != null && splitPlans.any { it.partZipHrefs.size > 1 }) {
                val ncxBytes = readEntryBytes(zip, ncxZipHref)
                if (ncxBytes != null) {
                    runCatching { updateNcxXml(ncxBytes, ncxZipHref, ncxZipHref.substringBeforeLast('/', ""), splitPlans) }
                        .getOrNull()
                        ?.let { modifiedEntries[ncxZipHref] = it }
                }
            }

            // 5. 写出 zip。
            writeZip(zip, originalEntries, originalNames, modifiedEntries, addedEntries, sourceEpub, outFile)
            return outFile
        } finally {
            zip.close()
        }
    }

    private fun writeZip(
        zip: ZipFile,
        originalEntries: List<ZipEntry>,
        originalNames: Set<String>,
        modifiedEntries: Map<String, ByteArray>,
        addedEntries: Map<String, ByteArray>,
        sourceEpub: File,
        outFile: File,
    ) {
        val writeTarget = if (outFile.canonicalPath == sourceEpub.canonicalPath) {
            File(outFile.parentFile, outFile.name + ".tmp-${System.nanoTime()}")
        } else {
            outFile
        }
        writeTarget.parentFile?.mkdirs()
        try {
            ZipOutputStream(writeTarget.outputStream().buffered()).use { zos ->
                val mimeBytes = "application/epub+zip".toByteArray(Charsets.US_ASCII)
                val crc = CRC32().apply { update(mimeBytes) }.value
                val mimeEntry = ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mimeBytes.size.toLong()
                    compressedSize = mimeBytes.size.toLong()
                    this.crc = crc
                }
                zos.putNextEntry(mimeEntry)
                zos.write(mimeBytes)
                zos.closeEntry()

                for (entry in originalEntries) {
                    val name = entry.name
                    if (name == "mimetype" || entry.isDirectory) continue
                    val bytes = modifiedEntries[name] ?: readEntryBytes(zip, name)
                        ?: throw IOException("Cannot read original EPUB entry: $name")
                    val ze = ZipEntry(name)
                    if (entry.time >= 0L) ze.time = entry.time
                    zos.putNextEntry(ze)
                    zos.write(bytes)
                    zos.closeEntry()
                }
                for ((name, bytes) in addedEntries) {
                    if (originalNames.contains(name)) continue
                    val ze = ZipEntry(name)
                    zos.putNextEntry(ze)
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
            if (writeTarget != outFile) {
                if (!writeTarget.renameTo(outFile)) {
                    writeTarget.copyTo(outFile, overwrite = true)
                    writeTarget.delete()
                }
            }
        } finally {
            if (writeTarget != outFile && writeTarget.exists()) writeTarget.delete()
        }
    }

    private fun resolveEditZipHref(
        edit: ChapterEdit,
        targets: List<ChapterTarget>,
        opfDir: String,
        zip: ZipFile,
        spineEntries: List<SpineEntry>,
    ): String? {
        val rawHrefs = listOfNotNull(
            edit.originalHref?.takeIf { it.isNotBlank() },
            targets.firstOrNull { it.chapterId == edit.chapterId }?.originalHref?.takeIf { it.isNotBlank() },
        )
        for (raw in rawHrefs) {
            val directNorm = normalizeZipPath(raw)
            if (zip.getEntry(directNorm) != null || spineEntries.any { it.zipHref == directNorm }) {
                return directNorm
            }
            val opfResolved = resolveZipHref(opfDir, raw)
            if (zip.getEntry(opfResolved) != null || spineEntries.any { it.zipHref == opfResolved }) {
                return opfResolved
            }
        }
        return rawHrefs.firstOrNull()?.let { normalizeZipPath(it) }
    }

    private fun findSpineMatchIndex(
        edit: ChapterEdit,
        targetZipHref: String?,
        spineEntries: List<SpineEntry>,
    ): Int? {
        if (targetZipHref != null) {
            val exact = spineEntries.firstOrNull { it.zipHref == targetZipHref }
            if (exact != null) return exact.spineListIndex
        }
        val cid = edit.chapterId?.takeIf { it.isNotBlank() }
            ?: edit.newChapters.firstOrNull()?.sourceChapterId?.takeIf { it.isNotBlank() }
            ?: return null
        val byChapterId = spineEntries.firstOrNull { it.chapterId == cid }
            ?: spineEntries.firstOrNull { it.idref == cid || (cid.startsWith("idref:") && it.idref == cid.removePrefix("idref:")) }
        return byChapterId?.spineListIndex
    }

    private fun updateNavXml(
        navBytes: ByteArray,
        navZipPath: String,
        navDir: String,
        splitPlans: List<SplitPlan>,
    ): ByteArray {
        val doc = parseXml(navBytes)
        val root = doc.documentElement ?: return navBytes
        val navElements = elementsByLocalName(root, "nav")
        val tocNav = navElements.firstOrNull { el ->
            val typeAttr = el.getAttribute("epub:type").ifBlank { el.getAttribute("type") }
            typeAttr.split(Regex("\\s+")).any { it.equals("toc", ignoreCase = true) }
        } ?: navElements.firstOrNull()
        val scope = tocNav ?: root
        val listContainer = firstElementByLocalName(scope, "ol")
            ?: doc.createElementNS(scope.namespaceURI ?: XHTML_NS, "ol").also { scope.appendChild(it) }
        val anchorLis = elementsByLocalName(listContainer, "li").filter { li ->
            findFirstAnchor(li) != null
        }

        for (plan in splitPlans) {
            if (plan.partZipHrefs.size <= 1) continue
            val anchorLi = anchorLis.firstOrNull { li ->
                val a = findFirstAnchor(li) ?: return@firstOrNull false
                val resolved = resolveZipHref(navDir, a.getAttribute("href"))
                resolved == plan.spineEntry.zipHref
            }
            val ns = anchorLi?.namespaceURI ?: scope.namespaceURI ?: XHTML_NS
            val liTag = anchorLi?.tagName ?: "li"
            val anchorA = anchorLi?.let { findFirstAnchor(it) }
            val newLis = plan.partZipHrefs.drop(1).mapIndexed { idx, partZip ->
                val li = doc.createElementNS(ns, liTag)
                val a = if (anchorA != null) {
                    doc.createElementNS(anchorA.namespaceURI ?: ns, anchorA.tagName)
                } else {
                    doc.createElementNS(ns, "a")
                }
                a.setAttribute("href", relativeHref(navDir, partZip))
                a.textContent = plan.partTitles.getOrElse(idx + 1) { plan.partTitles[0] }.ifBlank { "Section ${idx + 2}" }
                li.appendChild(a)
                li
            }
            if (anchorLi != null && anchorLi.parentNode != null) {
                val parent = anchorLi.parentNode
                val before = anchorLi.nextSibling
                for (li in newLis) parent.insertBefore(li, before)
            } else {
                for (li in newLis) listContainer.appendChild(li)
            }
        }
        return serializeXml(doc)
    }

    private fun updateNcxXml(
        ncxBytes: ByteArray,
        ncxZipPath: String,
        ncxDir: String,
        splitPlans: List<SplitPlan>,
    ): ByteArray {
        val doc = parseXml(ncxBytes)
        val root = doc.documentElement ?: return ncxBytes
        val navMap = firstElementByLocalName(root, "navMap") ?: return ncxBytes
        val existingNavPoints = elementsByLocalName(navMap, "navPoint")
        val usedNavIds = existingNavPoints
            .mapNotNull { np -> np.getAttribute("id").takeIf { it.isNotBlank() } }
            .toMutableSet()

        for (plan in splitPlans) {
            if (plan.partZipHrefs.size <= 1) continue
            val anchorNp = elementsByLocalName(navMap, "navPoint").firstOrNull { np ->
                val content = firstElementByLocalName(np, "content") ?: return@firstOrNull false
                resolveZipHref(ncxDir, content.getAttribute("src")) == plan.spineEntry.zipHref
            }
            val ns = anchorNp?.namespaceURI ?: navMap.namespaceURI
            val npTag = anchorNp?.tagName ?: "navPoint"
            val labelNs = anchorNp?.let { firstElementByLocalName(it, "navLabel")?.namespaceURI } ?: ns
            val contentNs = anchorNp?.let { firstElementByLocalName(it, "content")?.namespaceURI } ?: ns

            val newPoints = plan.partZipHrefs.drop(1).mapIndexed { idx, partZip ->
                val np = doc.createElementNS(ns, npTag)
                val id = uniqueId("nav_part_${plan.partTitles.hashCode().and(0xFFFF)}_${idx + 1}", usedNavIds)
                usedNavIds.add(id)
                np.setAttribute("id", id)

                val label = doc.createElementNS(labelNs, "navLabel")
                val text = doc.createElementNS(labelNs, "text")
                text.textContent = plan.partTitles.getOrElse(idx + 1) { plan.partTitles[0] }.ifBlank { "Section ${idx + 2}" }
                label.appendChild(text)
                np.appendChild(label)

                val content = doc.createElementNS(contentNs, "content")
                content.setAttribute("src", relativeHref(ncxDir, partZip))
                np.appendChild(content)
                np
            }
            if (anchorNp != null && anchorNp.parentNode != null) {
                val parent = anchorNp.parentNode
                val before = anchorNp.nextSibling
                for (np in newPoints) parent.insertBefore(np, before)
            } else {
                for (np in newPoints) navMap.appendChild(np)
            }
        }

        val allPoints = elementsByLocalName(root, "navPoint")
        if (allPoints.any { it.hasAttribute("playOrder") }) {
            allPoints.forEachIndexed { index, np -> np.setAttribute("playOrder", (index + 1).toString()) }
        }
        return serializeXml(doc)
    }

    private fun fallbackOpfPath(originalNames: Set<String>): String =
        originalNames.firstOrNull { it.endsWith(".opf", ignoreCase = true) }
            ?: throw IOException("EPUB without OPF package document")

    private fun findNavManifestItem(items: List<Element>): Element? =
        items.firstOrNull { item ->
            item.getAttribute("properties").split(Regex("\\s+")).any { it.equals("nav", ignoreCase = true) }
        }

    private fun readOpfLanguage(opfDoc: Document, root: Element): String {
        val metadata = firstElementByLocalName(root, "metadata") ?: return "zh"
        val lang = directChildElements(metadata, "language").firstOrNull()?.textContent?.trim()
        if (!lang.isNullOrBlank()) return lang
        val pkgLang = root.getAttribute("xml:lang").trim()
        return pkgLang.ifBlank { "zh" }
    }

    private fun findFirstAnchor(li: Element): Element? {
        val direct = li.childNodes
        for (i in 0 until direct.length) {
            val n = direct.item(i)
            if (n is Element && localNameOf(n) == "a") return n
        }
        return elementsByLocalName(li, "a").firstOrNull()
    }

    private fun uniqueSplitEntryPath(
        originalZipPath: String,
        partNumber: Int,
        usedNames: Set<String>,
    ): String {
        val dir = originalZipPath.substringBeforeLast('/', "")
        val fileName = originalZipPath.substringAfterLast('/')
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ".xhtml"
        val prefix = if (dir.isEmpty()) "" else "$dir/"
        var suffix = 0
        while (true) {
            val extra = if (suffix == 0) "" else "_$suffix"
            val candidate = "$prefix${base}__part$partNumber$extra$ext"
            if (!usedNames.contains(candidate)) return candidate
            suffix++
        }
    }

    private fun uniqueId(base: String, usedIds: Set<String>): String {
        val cleanBase = base.replace(Regex("[^A-Za-z0-9_.-]"), "_").let {
            if (it.firstOrNull()?.isLetter() == true || it.startsWith("_")) it else "id_$it"
        }.ifBlank { "item" }
        var candidate = cleanBase
        var i = 2
        while (usedIds.contains(candidate)) {
            candidate = "${cleanBase}_$i"
            i++
        }
        return candidate
    }

    internal fun buildChapterXhtml(
        title: String,
        bodyText: String,
        language: String = "zh",
        extraHeadLinks: List<String> = emptyList(),
    ): String {
        val cleanTitle = title.trim()
        val allLines = bodyText.replace("\r\n", "\n").replace('\r', '\n')
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        // 避免正文首行已包含标题时再重复输出 <h1>。
        val bodyLines = if (cleanTitle.isNotEmpty() && allLines.firstOrNull() == cleanTitle) {
            allLines.drop(1)
        } else {
            allLines
        }
        val paragraphs = bodyLines.joinToString("\n") { "    <p>${escapeXml(it)}</p>" }
            .ifEmpty { "    <p></p>" }
        val links = extraHeadLinks.joinToString("") { link ->
            val trimmed = link.trim()
            if (trimmed.endsWith("/>")) "\n    $trimmed" else "\n    ${trimmed.removeSuffix(">")} />"
        }
        val heading = if (cleanTitle.isNotEmpty()) "  <h1>${escapeXml(cleanTitle)}</h1>\n" else ""
        val lang = language.ifBlank { "zh" }
        return """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="${escapeXml(lang)}" lang="${escapeXml(lang)}">
  <head>
    <title>${escapeXml(cleanTitle.ifBlank { "Untitled" })}</title>$links
  </head>
  <body>
$heading$paragraphs
  </body>
</html>
"""
    }

    internal fun escapeXml(s: String): String {
        val sb = StringBuilder(s.length + 16)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                // 合法代理对（如 emoji 😀）按码点整体保留，XML 1.0 允许 U+10000..10FFFF。
                sb.append(c).append(s[i + 1])
                i += 2
                continue
            }
            val code = c.code
            val validXmlChar = code in 0x20..0xD7FF || code in 0xE000..0xFFFD ||
                c == '\t' || c == '\n' || c == '\r'
            if (!validXmlChar) {
                i++
                continue
            }
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    private fun extractHeadLinks(xhtmlBytes: ByteArray): List<String> {
        val text = decodeXmlBytes(xhtmlBytes)
        val headMatch = Regex("""<head\b[^>]*>(.*?)</head>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(text) ?: return emptyList()
        return Regex("""<link\b[^>]*?/?>""", RegexOption.IGNORE_CASE)
            .findAll(headMatch.groupValues[1])
            .map { it.value }
            .toList()
    }

    // ------------------------------------------------------------ ZIP / XML --

    private fun readEntryBytes(zip: ZipFile, name: String): ByteArray? {
        val entry = zip.getEntry(name) ?: return null
        if (entry.isDirectory) return null
        return zip.getInputStream(entry).use { it.readBytes() }
    }

    private fun newDocumentBuilderFactory(): DocumentBuilderFactory {
        val dbf = DocumentBuilderFactory.newInstance()
        dbf.isNamespaceAware = true
        runCatching { dbf.isExpandEntityReferences = false }
        runCatching { dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        runCatching { dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { dbf.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { dbf.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { dbf.setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        return dbf
    }

    private fun parseXml(bytes: ByteArray): Document =
        newDocumentBuilderFactory().newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun serializeXml(doc: Document): ByteArray {
        val baos = ByteArrayOutputStream()
        val tf = TransformerFactory.newInstance()
        runCatching { tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        val transformer = tf.newTransformer()
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8")
        transformer.setOutputProperty(OutputKeys.INDENT, "no")
        transformer.setOutputProperty(OutputKeys.METHOD, "xml")
        transformer.transform(DOMSource(doc), StreamResult(baos))
        return baos.toByteArray()
    }

    private fun decodeXmlBytes(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        val head = String(bytes, 0, minOf(bytes.size, 128), Charsets.US_ASCII)
        val enc = Regex("""encoding\s*=\s*["']([\w.-]+)["']""", RegexOption.IGNORE_CASE)
            .find(head)?.groupValues?.get(1)
        val cs = enc?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        return String(bytes, cs)
    }

    private fun createSameNsElement(doc: Document, ref: Element, fallbackTag: String): Element {
        val ns = ref.namespaceURI ?: doc.documentElement?.namespaceURI
        return doc.createElementNS(ns, ref.tagName.ifBlank { fallbackTag })
    }

    private fun localNameOf(el: Element): String =
        el.localName ?: el.tagName.substringAfter(':', el.tagName)

    private fun elementsByLocalName(root: Element, name: String): List<Element> {
        val result = ArrayList<Element>()
        fun walk(el: Element) {
            if (localNameOf(el) == name) result.add(el)
            val children = el.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child is Element) walk(child)
            }
        }
        walk(root)
        return result
    }

    private fun firstElementByLocalName(root: Element, name: String): Element? {
        if (localNameOf(root) == name) return root
        val children = root.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                firstElementByLocalName(child, name)?.let { return it }
            }
        }
        return null
    }

    private fun directChildElements(parent: Element, name: String): List<Element> {
        val result = ArrayList<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val n: Node = children.item(i)
            if (n is Element && localNameOf(n) == name) result.add(n)
        }
        return result
    }

    // --------------------------------------------------------------- paths --

    internal fun normalizeZipPath(raw: String): String {
        val clean = raw.replace('\\', '/').trim().removePrefix("/")
        return normalizeSegments(clean)
    }

    internal fun resolveZipHref(baseDir: String, href: String): String {
        val noFrag = href.trim().substringBefore('#').substringBefore('?')
        if (noFrag.isEmpty()) return baseDir
        val decoded = decodePercent(noFrag)
        val joined = when {
            decoded.startsWith("/") -> decoded.removePrefix("/")
            baseDir.isEmpty() -> decoded
            else -> "$baseDir/$decoded"
        }
        return normalizeSegments(joined)
    }

    private fun normalizeSegments(path: String): String {
        val out = ArrayList<String>()
        for (seg in path.replace('\\', '/').split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (out.isNotEmpty()) out.removeAt(out.lastIndex)
                else -> out.add(seg)
            }
        }
        return out.joinToString("/")
    }

    internal fun relativeHref(fromDir: String, toZipPath: String): String {
        val fromSegs = fromDir.replace('\\', '/').trim('/').split('/').filter { it.isNotEmpty() }
        val toSegs = toZipPath.replace('\\', '/').trim('/').split('/').filter { it.isNotEmpty() }
        var common = 0
        while (common < fromSegs.size && common < toSegs.size && fromSegs[common] == toSegs[common]) {
            common++
        }
        val ups = List(fromSegs.size - common) { ".." }
        val rest = toSegs.drop(common)
        return (ups + rest).joinToString("/") { encodeHrefSegment(it) }
    }

    private fun encodeHrefSegment(seg: String): String {
        val sb = StringBuilder(seg.length)
        val unreserved = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~".toSet()
        for (b in seg.toByteArray(Charsets.UTF_8)) {
            val ch = (b.toInt() and 0xFF).toChar()
            if (ch in unreserved) {
                sb.append(ch)
            } else {
                sb.append('%')
                sb.append((b.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
            }
        }
        return sb.toString()
    }

    private fun decodePercent(raw: String): String {
        if (!raw.contains('%')) return raw
        val bytes = java.io.ByteArrayOutputStream(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '%' && i + 2 < raw.length) {
                val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null && hex in 0..255) {
                    bytes.write(hex)
                    i += 3
                    continue
                }
            }
            bytes.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }
}
