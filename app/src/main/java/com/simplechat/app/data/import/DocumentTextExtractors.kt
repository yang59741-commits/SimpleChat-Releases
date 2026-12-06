package com.simplechat.app.data.import

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.util.zip.ZipInputStream
import kotlin.text.Charsets

/**
 * 零依赖 ZIP + XML 文档正文提取器。
 *
 * 统一处理 `.docx` / `.epub` / `.pptx` / `.xlsx` 四类本质为 ZIP 归档的文档：
 * 只需一次流式解压扫描（带总字节与条目上限，防止 ZIP 炸弹），纯 Kotlin 实现，
 * 既不引入 POI / PDFBox / epublib 等重型依赖，也能在 JVM 上直接做确定性单测。
 */
internal object DocumentTextExtractors {

    /** 单个长文档（PDF / EPUB / PPTX / XLSX）允许附带的字符上限，兼顾大上下文模型与内存占用。 */
    const val DOCUMENT_TEXT_MAX_CHARS = 300_000

    private const val MAX_ZIP_ENTRIES = 1024
    private const val MAX_TOTAL_UNCOMPRESSED_BYTES = 24L * 1024 * 1024
    private const val MAX_SINGLE_ENTRY_BYTES = 8 * 1024 * 1024

    enum class Format(val defaultExtension: String) {
        DOCX("docx"),
        EPUB("epub"),
        PPTX("pptx"),
        XLSX("xlsx"),
    }

    data class ExtractedDocument(
        val format: Format,
        val text: String,
        val truncated: Boolean = false,
        val totalChars: Int = text.length,
        val sectionCount: Int = 0,
    )

    /**
     * 自动识别并提取 ZIP 文档正文。
     * 无法识别为支持的文档格式（如普通压缩包）时返回 null。
     */
    fun extractZip(bytes: ByteArray, maxChars: Int = DOCUMENT_TEXT_MAX_CHARS): ExtractedDocument? {
        val entries = readRelevantZipEntries(bytes) ?: return null
        if (entries.isEmpty()) return null

        return when {
            "word/document.xml" in entries -> {
                val raw = docxXmlToText(entries.getValue("word/document.xml").decodeToString())
                finalize(Format.DOCX, raw, maxChars, sectionCount = 1)
            }

            entries.keys.any { it.equals("META-INF/container.xml", ignoreCase = true) } ||
                entries.keys.any { it.endsWith(".opf", ignoreCase = true) } -> {
                val (raw, chapters) = extractEpub(entries)
                finalize(Format.EPUB, raw, maxChars, sectionCount = chapters)
            }

            entries.keys.any { SLIDE_PATH_REGEX.matches(it) } -> {
                val (raw, slides) = extractPptx(entries)
                finalize(Format.PPTX, raw, maxChars, sectionCount = slides)
            }

            entries.keys.any { SHEET_PATH_REGEX.matches(it) } -> {
                val (raw, sheets) = extractXlsx(entries)
                finalize(Format.XLSX, raw, maxChars, sectionCount = sheets)
            }

            else -> null
        }
    }

    private fun finalize(
        format: Format,
        raw: String,
        maxChars: Int,
        sectionCount: Int,
    ): ExtractedDocument {
        val clean = raw.trim()
        if (clean.length <= maxChars) {
            return ExtractedDocument(
                format = format,
                text = clean,
                truncated = false,
                totalChars = clean.length,
                sectionCount = sectionCount,
            )
        }
        return ExtractedDocument(
            format = format,
            text = clean.substring(0, maxChars).trimEnd(),
            truncated = true,
            totalChars = clean.length,
            sectionCount = sectionCount,
        )
    }

    class ArchiveLimitExceeded : java.io.IOException()

    private fun readRelevantZipEntries(bytes: ByteArray): Map<String, ByteArray>? = runCatching {
        val out = LinkedHashMap<String, ByteArray>()
        var totalRead = 0L
        var entryCount = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            val buf = ByteArray(8192)
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ZIP_ENTRIES) throw ArchiveLimitExceeded()
                val name = normalizeZipPath(entry.name)
                val capture = !entry.isDirectory && isUsefulDocumentEntry(name)
                val content = if (capture) ByteArrayOutputStream() else null
                var entryBytes = 0
                while (true) {
                    val read = zip.read(buf)
                    if (read <= 0) break
                    entryBytes += read
                    totalRead += read
                    if (totalRead > MAX_TOTAL_UNCOMPRESSED_BYTES || (capture && entryBytes > MAX_SINGLE_ENTRY_BYTES)) {
                        throw ArchiveLimitExceeded()
                    }
                    content?.write(buf, 0, read)
                }
                if (content != null) out[name] = content.toByteArray()
                zip.closeEntry()
            }
        }
        out
    }.getOrElse {
        if (it is ArchiveLimitExceeded) throw it
        if (it is java.io.IOException) null else throw it
    }

    private fun isUsefulDocumentEntry(name: String): Boolean {
        val lower = name.lowercase()
        if (lower == "word/document.xml") return true
        if (lower == "meta-inf/container.xml") return true
        if (lower.endsWith(".opf")) return true
        if (lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")) return true
        if (lower == "ppt/presentation.xml" || lower == "ppt/_rels/presentation.xml.rels" || SLIDE_RELS_REGEX.matches(name)) return true
        if (SLIDE_PATH_REGEX.matches(name) || NOTES_SLIDE_PATH_REGEX.matches(name)) return true
        if (lower == "xl/sharedstrings.xml" || lower == "xl/workbook.xml" || lower == "xl/_rels/workbook.xml.rels") return true
        if (SHEET_PATH_REGEX.matches(name)) return true
        return false
    }

    // ── EPUB ──────────────────────────────────────────────────────────

    internal fun extractEpub(entries: Map<String, ByteArray>): Pair<String, Int> {
        val byLower = entries.entries.associate { it.key.lowercase() to (it.key to it.value) }
        val containerXml = byLower["meta-inf/container.xml"]?.second?.decodeToString()
        val opfPath = containerXml?.let(::parseEpubOpfPath)
            ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }

        val orderedPaths = if (opfPath != null) {
            val opfEntry = byLower[normalizeZipPath(opfPath).lowercase()]
            if (opfEntry != null) {
                parseEpubSpinePaths(opfEntry.first, opfEntry.second.decodeToString())
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }

        val candidates = if (orderedPaths.isNotEmpty()) {
            orderedPaths.mapNotNull { path ->
                byLower[path.lowercase()]?.second
            }
        } else {
            entries.entries
                .filter { (k, _) ->
                    val l = k.lowercase()
                    (l.endsWith(".xhtml") || l.endsWith(".html") || l.endsWith(".htm")) &&
                        !l.contains("toc.") && !l.endsWith("nav.xhtml")
                }
                .sortedBy { it.key }
                .map { it.value }
        }

        val chapters = mutableListOf<String>()
        for (rawBytes in candidates) {
            val text = xhtmlToPlainText(rawBytes.decodeToString())
            if (text.isNotBlank()) chapters += text
        }
        return chapters.joinToString("\n\n---\n\n") to chapters.size
    }

    private fun parseEpubOpfPath(containerXml: String): String? {
        val match = FULL_PATH_ATTR_REGEX.find(containerXml) ?: return null
        return decodeXmlEntities(match.groupValues[1]).trim().takeIf { it.isNotEmpty() }
    }

    private fun parseEpubSpinePaths(opfPath: String, opfXml: String): List<String> {
        val baseDir = opfPath.substringBeforeLast('/', missingDelimiterValue = "")
        val manifest = LinkedHashMap<String, String>()
        for (match in XML_ITEM_TAG_REGEX.findAll(opfXml)) {
            val attrs = match.groupValues[1]
            val id = attrValue(attrs, "id") ?: continue
            val href = attrValue(attrs, "href") ?: continue
            val mediaType = attrValue(attrs, "media-type").orEmpty().lowercase()
            if (mediaType.isEmpty() || mediaType.contains("html") || mediaType.contains("xml")) {
                manifest[id] = href
            }
        }
        val spine = mutableListOf<String>()
        for (match in XML_ITEMREF_TAG_REGEX.findAll(opfXml)) {
            val attrs = match.groupValues[1]
            val idref = attrValue(attrs, "idref") ?: continue
            val href = manifest[idref] ?: continue
            val decodedHref = runCatching { URLDecoder.decode(href.substringBefore('#'), Charsets.UTF_8.name()) }
                .getOrDefault(href.substringBefore('#'))
            val resolved = if (baseDir.isEmpty()) decodedHref else "$baseDir/$decodedHref"
            spine += normalizeZipPath(resolved)
        }
        return spine
    }

    internal fun xhtmlToPlainText(xhtml: String): String {
        var s = xhtml
            .replace(XML_COMMENT_REGEX, " ")
            .replace(HEAD_BLOCK_REGEX, " ")
            .replace(SCRIPT_STYLE_BLOCK_REGEX, " ")
            .replace(SVG_BLOCK_REGEX, " ")
        s = s.replace(BR_TAG_REGEX, "\n")
        s = s.replace(BLOCK_END_TAG_REGEX, "\n\n")
        s = s.replace(LINE_END_TAG_REGEX, "\n")
        s = s.replace(ANY_TAG_REGEX, "")
        s = decodeXmlEntities(s)
        return cleanMultilineText(s)
    }

    // ── PPTX ──────────────────────────────────────────────────────────

    internal fun extractPptx(entries: Map<String, ByteArray>): Pair<String, Int> {
        val presentation = entries["ppt/presentation.xml"]?.decodeToString()
        val slides = if (presentation != null) {
            val targets = relationships(entries, "ppt/presentation.xml", "slide")
            SLIDE_ID_REGEX.findAll(presentation).mapNotNull {
                targets[attrValue(it.groupValues[1], "r:id")]
            }.toList()
        } else {
            entries.keys.filter { SLIDE_PATH_REGEX.matches(it) }
                .sortedBy { SLIDE_PATH_REGEX.matchEntire(it)!!.groupValues[1].toIntOrNull() }
        }

        val rendered = mutableListOf<String>()
        for ((position, path) in slides.withIndex()) {
            val data = entries[path] ?: continue
            val num = position + 1
            val slideText = drawingMlToText(data.decodeToString())
            val notesPath = relationships(entries, path, "notesSlide").values.firstOrNull()
                ?: if (presentation == null) {
                    SLIDE_PATH_REGEX.matchEntire(path)?.let { "ppt/notesSlides/notesSlide${it.groupValues[1]}.xml" }
                } else null
            val notesText = entries[notesPath]?.let { drawingMlToText(it.decodeToString()) }.orEmpty()
            if (slideText.isBlank() && notesText.isBlank()) continue
            val block = buildString {
                append("--- Slide ").append(num).append(" ---")
                if (slideText.isNotBlank()) {
                    append('\n').append(slideText)
                }
                if (notesText.isNotBlank()) {
                    append("\n[Notes]\n").append(notesText)
                }
            }
            rendered += block
        }
        return rendered.joinToString("\n\n") to rendered.size
    }

    private fun relationships(entries: Map<String, ByteArray>, source: String, type: String): Map<String, String> {
        val directory = source.substringBeforeLast('/')
        val rels = entries["$directory/_rels/${source.substringAfterLast('/')}.rels"] ?: return emptyMap()
        return buildMap {
            for (match in XML_RELATIONSHIP_REGEX.findAll(rels.decodeToString())) {
                val attrs = match.groupValues[1]
                if (attrValue(attrs, "Type")?.substringAfterLast('/') != type || attrValue(attrs, "TargetMode") == "External") continue
                val id = attrValue(attrs, "Id") ?: continue
                val target = attrValue(attrs, "Target")?.let(::decodeXmlEntities) ?: continue
                put(id, normalizeZipPath(if (target.startsWith('/')) target else "$directory/$target"))
            }
        }
    }

    internal fun drawingMlToText(xml: String): String {
        val paragraphs = mutableListOf<String>()
        for (pMatch in DRAWING_P_REGEX.findAll(xml)) {
            val body = pMatch.groupValues[1]
            val sb = StringBuilder()
            var cursor = 0
            for (token in DRAWING_INLINE_TOKEN_REGEX.findAll(body)) {
                val tag = token.value
                when {
                    tag.startsWith("<a:br") -> sb.append('\n')
                    tag.startsWith("<a:tab") -> sb.append('\t')
                    else -> {
                        val content = token.groupValues[1]
                        sb.append(decodeXmlEntities(content))
                    }
                }
                cursor = token.range.last + 1
            }
            if (cursor == 0) continue
            val line = sb.toString().trim()
            if (line.isNotEmpty()) paragraphs += line
        }
        return paragraphs.joinToString("\n")
    }

    // ── XLSX ──────────────────────────────────────────────────────────

    internal fun extractXlsx(entries: Map<String, ByteArray>): Pair<String, Int> {
        val byLower = entries.entries.associate { it.key.lowercase() to it.value }
        val sharedStrings = byLower["xl/sharedstrings.xml"]
            ?.let { parseSharedStrings(it.decodeToString()) }
            .orEmpty()
        val sheetNames = parseWorkbookSheetNames(
            workbookXml = byLower["xl/workbook.xml"]?.decodeToString(),
            relsXml = byLower["xl/_rels/workbook.xml.rels"]?.decodeToString(),
        )

        val sheets = entries.entries
            .mapNotNull { (path, data) ->
                val num = SHEET_PATH_REGEX.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()
                    ?: return@mapNotNull null
                Triple(num, path.lowercase(), data)
            }
            .sortedBy { it.first }

        val rendered = mutableListOf<String>()
        for ((num, lowerPath, data) in sheets) {
            val name = sheetNames[lowerPath] ?: sheetNames["sheet$num"] ?: "Sheet$num"
            val rows = parseWorksheetRows(data.decodeToString(), sharedStrings)
            if (rows.isEmpty()) continue
            val table = buildString {
                append("--- Sheet: ").append(name).append(" ---\n")
                rows.forEachIndexed { idx, cells ->
                    if (idx > 0) append('\n')
                    append(cells.joinToString(" | "))
                }
            }
            rendered += table
        }
        return rendered.joinToString("\n\n") to rendered.size
    }

    internal fun parseSharedStrings(xml: String): List<String> {
        val out = mutableListOf<String>()
        for (siMatch in XLSX_SI_REGEX.findAll(xml)) {
            val body = siMatch.groupValues[1]
            val sb = StringBuilder()
            for (tMatch in XLSX_T_REGEX.findAll(body)) {
                sb.append(decodeXmlEntities(tMatch.groupValues[1]))
            }
            out += sb.toString()
        }
        return out
    }

    private fun parseWorkbookSheetNames(workbookXml: String?, relsXml: String?): Map<String, String> {
        if (workbookXml.isNullOrBlank()) return emptyMap()
        val relTargets = HashMap<String, String>()
        if (!relsXml.isNullOrBlank()) {
            for (rel in XML_RELATIONSHIP_REGEX.findAll(relsXml)) {
                val attrs = rel.groupValues[1]
                val id = attrValue(attrs, "Id") ?: continue
                val target = attrValue(attrs, "Target") ?: continue
                val normalized = normalizeZipPath(
                    if (target.startsWith("/")) target.removePrefix("/") else "xl/$target",
                ).lowercase()
                relTargets[id] = normalized
            }
        }
        val names = LinkedHashMap<String, String>()
        var seq = 0
        for (sheet in XLSX_SHEET_TAG_REGEX.findAll(workbookXml)) {
            seq++
            val attrs = sheet.groupValues[1]
            val name = attrValue(attrs, "name")?.let(::decodeXmlEntities)?.trim().orEmpty()
            if (name.isEmpty()) continue
            val rid = attrValue(attrs, "r:id") ?: attrValue(attrs, "id")
            val target = rid?.let(relTargets::get)
            if (target != null) names[target] = name
            names["sheet$seq"] = name
        }
        return names
    }

    internal fun parseWorksheetRows(xml: String, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        for (rowMatch in XLSX_ROW_REGEX.findAll(xml)) {
            val rowBody = rowMatch.groupValues[1]
            val sparse = mutableListOf<Pair<Int, String>>()
            var fallbackCol = 0
            for (cellMatch in XLSX_CELL_REGEX.findAll(rowBody)) {
                val attrs = cellMatch.groupValues[1]
                val body = cellMatch.groupValues[2]
                val ref = attrValue(attrs, "r")
                val col = ref?.let(::columnIndexFromCellRef) ?: fallbackCol
                fallbackCol = col + 1
                if (body.isBlank() || col !in 0 until 16_384) continue
                val type = attrValue(attrs, "t").orEmpty()
                val value = when (type) {
                    "s" -> {
                        val idx = XLSX_V_REGEX.find(body)?.groupValues?.get(1)?.trim()?.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                    }
                    "inlineStr" -> {
                        val sb = StringBuilder()
                        for (t in XLSX_T_REGEX.findAll(body)) {
                            sb.append(decodeXmlEntities(t.groupValues[1]))
                        }
                        sb.toString()
                    }
                    "b" -> {
                        val v = XLSX_V_REGEX.find(body)?.groupValues?.get(1)?.trim()
                        if (v == "1") "TRUE" else "FALSE"
                    }
                    else -> {
                        XLSX_V_REGEX.find(body)?.groupValues?.get(1)?.let(::decodeXmlEntities).orEmpty()
                    }
                }.replace('\n', ' ').replace('\r', ' ').trim()
                if (value.isNotEmpty()) sparse += col to value
            }
            if (sparse.isEmpty()) continue
            val maxCol = sparse.maxOf { it.first }
            // A worksheet can place one value in XFD. Keep sparse rows readable without
            // materializing thousands of blank columns for each input row.
            if (maxCol >= 64 && maxCol + 1 > sparse.size * 4) {
                rows += sparse.map { (col, value) -> "${excelColumnName(col)}: $value" }
                continue
            }
            val dense = MutableList(maxCol + 1) { "" }
            for ((col, value) in sparse) {
                if (col in dense.indices) dense[col] = value
            }
            rows += dense
        }
        return rows
    }

    private fun excelColumnName(index: Int): String = buildString {
        var col = index + 1
        while (col > 0) {
            append('A' + (col - 1) % 26)
            col = (col - 1) / 26
        }
        reverse()
    }

    internal fun columnIndexFromCellRef(ref: String): Int? {
        var col = 0
        var letters = 0
        for (ch in ref) {
            val upper = ch.uppercaseChar()
            if (upper in 'A'..'Z') {
                col = col * 26 + (upper - 'A' + 1)
                letters++
            } else {
                break
            }
        }
        return if (letters > 0) col - 1 else null
    }

    // ── Shared XML / Path Helpers ─────────────────────────────────────

    internal fun normalizeZipPath(raw: String): String {
        val parts = ArrayDeque<String>()
        raw.replace('\\', '/').split('/').forEach { segment ->
            when {
                segment.isEmpty() || segment == "." -> Unit
                segment == ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(segment)
            }
        }
        return parts.joinToString("/")
    }

    private fun attrValue(attrs: String, name: String): String? {
        val regex = Regex("""(?:^|\s)${Regex.escape(name)}\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        val m = regex.find(attrs) ?: return null
        return m.groupValues[1].ifEmpty { m.groupValues[2] }
    }

    internal fun decodeXmlEntities(text: String): String {
        if ('&' !in text) return text
        return ENTITY_REGEX.replace(text) { m ->
            val entity = m.groupValues[1]
            when {
                entity.equals("amp", true) -> "&"
                entity.equals("lt", true) -> "<"
                entity.equals("gt", true) -> ">"
                entity.equals("quot", true) -> "\""
                entity.equals("apos", true) -> "'"
                entity.equals("nbsp", true) -> " "
                entity.equals("mdash", true) -> "—"
                entity.equals("ndash", true) -> "–"
                entity.equals("hellip", true) -> "…"
                entity.equals("copy", true) -> "©"
                entity.equals("lsquo", true) -> "‘"
                entity.equals("rsquo", true) -> "’"
                entity.equals("ldquo", true) -> "“"
                entity.equals("rdquo", true) -> "”"
                entity.startsWith("#x", ignoreCase = true) -> {
                    val code = entity.substring(2).toIntOrNull(16)
                    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
                }
                entity.startsWith("#") -> {
                    val code = entity.substring(1).toIntOrNull()
                    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
                }
                else -> m.value
            }
        }
    }

    internal fun cleanMultilineText(text: String): String {
        val lines = text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .map { it.replace(HORIZONTAL_SPACE_REGEX, " ").trim() }
        val out = StringBuilder()
        var consecutiveBlanks = 0
        for (line in lines) {
            if (line.isEmpty()) {
                consecutiveBlanks++
                if (consecutiveBlanks == 1 && out.isNotEmpty()) out.append('\n')
            } else {
                consecutiveBlanks = 0
                if (out.isNotEmpty()) out.append('\n')
                out.append(line)
            }
        }
        return out.toString().trim()
    }

    private val SLIDE_ID_REGEX = Regex("""<(?:\w+:)?sldId\b([^>]*)/?>""")
    private val SLIDE_RELS_REGEX = Regex("""^ppt/slides/_rels/slide\d+\.xml\.rels$""", RegexOption.IGNORE_CASE)
    private val SLIDE_PATH_REGEX = Regex("""^ppt/slides/slide(\d+)\.xml$""", RegexOption.IGNORE_CASE)
    private val NOTES_SLIDE_PATH_REGEX = Regex("""^ppt/notesSlides/notesSlide(\d+)\.xml$""", RegexOption.IGNORE_CASE)
    private val SHEET_PATH_REGEX = Regex("""^xl/worksheets/sheet(\d+)\.xml$""", RegexOption.IGNORE_CASE)

    private val FULL_PATH_ATTR_REGEX = Regex("""full-path\s*=\s*"([^"]+)"""")
    private val XML_ITEM_TAG_REGEX = Regex("""<(?:\w+:)?item\b([^>]*)/?>""", RegexOption.IGNORE_CASE)
    private val XML_ITEMREF_TAG_REGEX = Regex("""<(?:\w+:)?itemref\b([^>]*)/?>""", RegexOption.IGNORE_CASE)
    private val XML_RELATIONSHIP_REGEX = Regex("""<Relationship\b([^>]*)/?>""", RegexOption.IGNORE_CASE)
    private val XLSX_SHEET_TAG_REGEX = Regex("""<(?:\w+:)?sheet\b([^>]*)/?>""", RegexOption.IGNORE_CASE)

    private val XML_COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
    private val HEAD_BLOCK_REGEX = Regex("""<head\b[^>]*>[\s\S]*?</head>""", RegexOption.IGNORE_CASE)
    private val SCRIPT_STYLE_BLOCK_REGEX = Regex("""<(script|style|noscript)\b[^>]*>[\s\S]*?</\1>""", RegexOption.IGNORE_CASE)
    private val SVG_BLOCK_REGEX = Regex("""<svg\b[^>]*>[\s\S]*?</svg>""", RegexOption.IGNORE_CASE)
    private val BR_TAG_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val BLOCK_END_TAG_REGEX = Regex("""</(?:p|div|section|article|blockquote|h[1-6]|pre|header|footer|aside|nav)>""", RegexOption.IGNORE_CASE)
    private val LINE_END_TAG_REGEX = Regex("""</(?:li|tr|dt|dd)>""", RegexOption.IGNORE_CASE)
    private val ANY_TAG_REGEX = Regex("""<[^>]+>""")

    private val DRAWING_P_REGEX = Regex("""<a:p\b[^>]*>([\s\S]*?)</a:p>""")
    private val DRAWING_INLINE_TOKEN_REGEX = Regex("""<a:br\b[^>]*/>|<a:tab\b[^>]*/>|<a:t\b[^>]*>([\s\S]*?)</a:t>""")

    private val XLSX_SI_REGEX = Regex("""<si\b[^>]*?(?:/\s*>|>([\s\S]*?)</si>)""")
    private val XLSX_T_REGEX = Regex("""<t\b[^>]*?(?:/\s*>|>([\s\S]*?)</t>)""")
    private val XLSX_ROW_REGEX = Regex("""<row\b[^>]*?(?:/\s*>|>([\s\S]*?)</row>)""")
    private val XLSX_CELL_REGEX = Regex("""<c\b([^>]*?)(?:/\s*>|>([\s\S]*?)</c>)""")
    private val XLSX_V_REGEX = Regex("""<v\b[^>]*>([\s\S]*?)</v>""")

    private val ENTITY_REGEX = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);""")
    private val HORIZONTAL_SPACE_REGEX = Regex("""[ \t\u00A0]+""")
}
