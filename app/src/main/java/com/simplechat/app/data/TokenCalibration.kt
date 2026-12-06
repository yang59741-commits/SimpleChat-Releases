package com.simplechat.app.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 用服务端回报的真实 `prompt_tokens` 校准本地估算（[TokenEstimate]）。
 *
 * 本地估算已按模型所属 [com.simplechat.app.net.TokenizerFamily] 加权，但不同中转/版本
 * 仍可能存在乘性偏差。服务端每次都会回报这一轮请求实际吃了多少输入 token，
 * 拿它和**发送当时的估算**相除，得到按模型持久化的修正系数，之后的估算乘上它即可。
 *
 * 只修**乘性**偏差（分词器差异），不修加法项（工具定义、记忆注入等固定开销）。
 * 所以小样本不采纳；达到 [MIN_SAMPLE_TOKENS] 后进入指数滑动平均平滑更新。
 *
 * 纯函数，可直接单测。
 */
object TokenCalibration {

    /** 估算低于此值的样本不采纳（固定开销占比高，容易把系数拉偏）。 */
    const val MIN_SAMPLE_TOKENS = 4_000

    /** 估算达到此值后按满权重参与校准（冷启动可直接采纳，后续样本使用 [MAX_NEW_WEIGHT]）。 */
    const val FULL_WEIGHT_SAMPLE_TOKENS = 12_000

    /** 系数夹在这个范围：超出基本是上游异常（错报 / 命中缓存口径不同），不该照单全收。 */
    const val MIN_FACTOR = 0.5f
    const val MAX_FACTOR = 2.5f

    /** 持久化校准表的最大条目数，超出时仅保留最近写入的条目。 */
    const val MAX_ENTRIES = 64

    /** 后续样本在 [MIN_SAMPLE_TOKENS] 门槛处的最小融合权重（强阻尼，防止短样本拉扯长会话）。 */
    const val MIN_NEW_WEIGHT = 0.10f

    /** 后续样本在 [FULL_WEIGHT_SAMPLE_TOKENS] 及以上的最大融合权重。 */
    const val MAX_NEW_WEIGHT = 0.25f

    /** 单次更新允许相对旧系数的最大步进比例（±15%），隔离单次极端异常样本。 */
    const val MAX_STEP_RATIO = 0.15f

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 吸收一个样本，返回新的系数；样本不可用时返回 `null`（调用方保持原值）。
     *
     * @param previous 该模型已有的系数
     * @param estimated 发送当时的**原始**估算（未乘系数）
     * @param real 服务端回报的 `prompt_tokens`
     */
    fun next(previous: Float?, estimated: Int, real: Int): Float? {
        if (estimated < MIN_SAMPLE_TOKENS || real <= 0) return null
        val ratio = (real.toFloat() / estimated).coerceIn(MIN_FACTOR, MAX_FACTOR)
        val span = (FULL_WEIGHT_SAMPLE_TOKENS - MIN_SAMPLE_TOKENS).toFloat()
        if (previous == null || !previous.isFinite() || previous <= 0f) {
            if (estimated >= FULL_WEIGHT_SAMPLE_TOKENS) return ratio
            val w = 0.35f + 0.65f * ((estimated - MIN_SAMPLE_TOKENS).toFloat() / span)
            return (1.0f * (1f - w) + ratio * w).coerceIn(MIN_FACTOR, MAX_FACTOR)
        }
        val progress = (estimated - MIN_SAMPLE_TOKENS)
            .coerceIn(0, FULL_WEIGHT_SAMPLE_TOKENS - MIN_SAMPLE_TOKENS)
            .toFloat() / span
        val weight = MIN_NEW_WEIGHT + (MAX_NEW_WEIGHT - MIN_NEW_WEIGHT) * progress
        val blended = previous * (1f - weight) + ratio * weight
        val maxDelta = previous * MAX_STEP_RATIO
        return blended.coerceIn(previous - maxDelta, previous + maxDelta).coerceIn(MIN_FACTOR, MAX_FACTOR)
    }

    /** 把系数用到估算上；没有系数时原样返回。 */
    fun apply(estimate: Int, factor: Float?): Int =
        if (factor == null) estimate else (estimate * factor).toInt()

    /** 将校准系数表编码为 JSON，自动过滤非法值、夹紧范围并限制最多 [MAX_ENTRIES] 条。 */
    fun encodeMap(calibrations: Map<String, Float>): String =
        json.encodeToString(sanitize(calibrations))

    /** 从 JSON 解码校准系数表；损坏或空白时回落为空表，并夹紧范围与条目数。 */
    fun decodeMap(raw: String?): Map<String, Float> {
        if (raw.isNullOrBlank()) return emptyMap()
        val parsed = runCatching { json.decodeFromString<Map<String, Float>>(raw) }.getOrNull()
            ?: return emptyMap()
        return sanitize(parsed)
    }

    private fun sanitize(input: Map<String, Float>): Map<String, Float> {
        if (input.isEmpty()) return emptyMap()
        val valid = input.entries
            .filter { (key, value) -> key.isNotBlank() && value.isFinite() && value > 0f }
            .takeLast(MAX_ENTRIES)
        if (valid.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, Float>(valid.size)
        for ((key, value) in valid) {
            result[key.trim()] = value.coerceIn(MIN_FACTOR, MAX_FACTOR)
        }
        return result
    }
}
