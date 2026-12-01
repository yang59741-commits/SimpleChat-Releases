package com.simplechat.app.embedding

import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 对称 Int8 标量量化与纯整数余弦点积。
 *
 * 存储布局（`4 + D` 字节）：
 * - 前 4 字节（小端 IEEE-754 Float）：量化向量的逆范数 `1 / ||q||_2`；
 * - 后 D 字节：对称量化后的有符号 `Int8` 分量 `[-127, 127]`。
 *
 * 内层循环只需做 `Int * Int` 累加，循环外乘一次 `invNormA * invNormB`，
 * 5,000 条 512 维向量仅占 ~2.5 MB，单次全表扫描耗时 < 2 ms。
 */
internal object VectorQuantizer {

    fun quantize(values: FloatArray): ByteArray {
        require(values.isNotEmpty()) { "Empty embedding vector" }
        var sumSq = 0.0
        for (v in values) {
            require(v.isFinite()) { "Non-finite embedding component" }
            sumSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(sumSq)
        require(norm > 1e-12) { "Zero-norm embedding vector" }

        var maxAbs = 0.0
        for (v in values) {
            val u = abs(v.toDouble() / norm)
            if (u > maxAbs) maxAbs = u
        }
        require(maxAbs > 1e-12) { "Degenerate embedding vector" }

        val out = ByteArray(4 + values.size)
        var qNormSq = 0L
        val scale = 127.0 / maxAbs
        for (i in values.indices) {
            val u = values[i].toDouble() / norm
            val q = (u * scale).roundToInt().coerceIn(-127, 127)
            out[4 + i] = q.toByte()
            qNormSq += q.toLong() * q.toLong()
        }
        require(qNormSq > 0L) { "Quantized vector collapsed to zero" }
        val invNorm = (1.0 / sqrt(qNormSq.toDouble())).toFloat()
        writeFloatLe(out, 0, invNorm)
        return out
    }

    fun dimensionsOf(blob: ByteArray): Int = (blob.size - 4).coerceAtLeast(0)

    fun cosine(a: ByteArray, b: ByteArray): Float {
        if (a.size != b.size || a.size <= 4) return 0f
        val invA = readFloatLe(a, 0)
        val invB = readFloatLe(b, 0)
        if (!invA.isFinite() || !invB.isFinite()) return 0f
        var dot = 0
        for (i in 4 until a.size) {
            dot += a[i].toInt() * b[i].toInt()
        }
        return (dot.toFloat() * invA * invB).coerceIn(-1f, 1f)
    }

    /** 128-bit SHA-256 前缀哈希：用于判定文本是否变化，避免未改动内容重复请求计费。 */
    fun contentHash(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (i in 0 until 16) {
            val b = digest[i].toInt() and 0xff
            sb.append(HEX[b ushr 4]).append(HEX[b and 0x0f])
        }
        return sb.toString()
    }

    private fun writeFloatLe(buf: ByteArray, offset: Int, value: Float) {
        val bits = value.toRawBits()
        buf[offset] = (bits and 0xff).toByte()
        buf[offset + 1] = ((bits ushr 8) and 0xff).toByte()
        buf[offset + 2] = ((bits ushr 16) and 0xff).toByte()
        buf[offset + 3] = ((bits ushr 24) and 0xff).toByte()
    }

    private fun readFloatLe(buf: ByteArray, offset: Int): Float {
        val bits = (buf[offset].toInt() and 0xff) or
            ((buf[offset + 1].toInt() and 0xff) shl 8) or
            ((buf[offset + 2].toInt() and 0xff) shl 16) or
            ((buf[offset + 3].toInt() and 0xff) shl 24)
        return Float.fromBits(bits)
    }

    private val HEX = "0123456789abcdef".toCharArray()
}

/** A2 范围文本清洗与截断：跳过代码块、剔除极短寒暄、严控单条长度以节省 Token。 */
internal object EmbeddingText {
    const val USER_CHAR_CAP = 400
    const val MEMORY_CHAR_CAP = 500
    const val SUMMARY_CHAR_CAP = 600

    private val CodeFencePattern = Regex("```[\\s\\S]*?(?:```|$)|~~~[\\s\\S]*?(?:~~~|$)")
    private val LocalMarkerPattern = Regex("【(?:记忆|会话)[：:][^】\\r\\n]+】")
    private val WhitespacePattern = Regex("\\s+")

    fun forMemory(topic: String, content: String): String {
        val cleanTopic = topic.replace(WhitespacePattern, " ").trim()
        val cleanContent = content.replace(WhitespacePattern, " ").trim()
        if (cleanContent.isEmpty()) return ""
        val combined = if (cleanTopic.isEmpty()) cleanContent else "[$cleanTopic] $cleanContent"
        return combined.take(MEMORY_CHAR_CAP)
    }

    fun forSummary(title: String, summary: String, keywords: String, defaultTitle: String = "新对话"): String {
        val cleanTitle = title.replace(WhitespacePattern, " ").trim()
        val cleanSummary = summary.replace(WhitespacePattern, " ").trim()
        val cleanKeywords = keywords.replace(WhitespacePattern, " ").trim()
        val meaningfulTitle = cleanTitle.isNotEmpty() && cleanTitle != defaultTitle && !cleanTitle.equals("New chat", ignoreCase = true)
        if (cleanSummary.isNotEmpty()) {
            return buildString {
                if (meaningfulTitle) append("标题：").append(cleanTitle.take(120)).append('\n')
                append("摘要：").append(cleanSummary.take(360))
                if (cleanKeywords.isNotEmpty()) append("\n关键词：").append(cleanKeywords.take(160))
            }.take(SUMMARY_CHAR_CAP)
        }
        return if (meaningfulTitle && hasSubstantiveText(cleanTitle)) {
            "标题：${cleanTitle.take(120)}"
        } else {
            ""
        }
    }

    fun forUserMessage(content: String, attachmentText: String = ""): String {
        val stripped = content
            .replace(CodeFencePattern, " ")
            .replace(LocalMarkerPattern, "")
        val combined = if (attachmentText.isBlank()) stripped else "$stripped\n$attachmentText"
        val clean = combined.replace(WhitespacePattern, " ").trim()
        if (!hasSubstantiveText(clean)) return ""
        return clean.take(USER_CHAR_CAP)
    }

    /** 至少约 4 个汉字或 8 个字母数字，过滤「好」「继续」「谢谢」「1」等无检索价值的短句。 */
    internal fun hasSubstantiveText(text: String): Boolean {
        var score = 0
        for (ch in text) {
            when {
                Character.UnicodeScript.of(ch.code) in CJK_SCRIPTS -> score += 2
                Character.isLetterOrDigit(ch) -> score += 1
            }
            if (score >= 8) return true
        }
        return false
    }

    private val CJK_SCRIPTS = setOf(
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL,
    )
}

/** Reciprocal Rank Fusion (RRF)：无量纲融合词面 BM25 排名与语义余弦排名。 */
internal object RrfFusion {
    data class FusedId(
        val id: String,
        val score: Double,
        val inLexical: Boolean,
        val inSemantic: Boolean,
    )

    fun fuse(
        lexicalIds: List<String>,
        semanticIds: List<String>,
        k: Int = 60,
        semanticWeight: Double = 0.95,
    ): List<FusedId> {
        if (lexicalIds.isEmpty() && semanticIds.isEmpty()) return emptyList()
        val scores = LinkedHashMap<String, Double>(lexicalIds.size + semanticIds.size)
        val lexSet = HashSet<String>(lexicalIds.size)
        val semSet = HashSet<String>(semanticIds.size)
        lexicalIds.forEachIndexed { index, id ->
            if (lexSet.add(id)) {
                scores[id] = (scores[id] ?: 0.0) + 1.0 / (k + index + 1)
            }
        }
        semanticIds.forEachIndexed { index, id ->
            if (semSet.add(id)) {
                scores[id] = (scores[id] ?: 0.0) + semanticWeight / (k + index + 1)
            }
        }
        return scores.entries
            .map { (id, score) -> FusedId(id, score, id in lexSet, id in semSet) }
            .sortedByDescending { it.score }
    }
}
