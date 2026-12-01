package com.simplechat.app.data

/**
 * 用服务端回报的真实 `prompt_tokens` 校准本地估算（[TokenEstimate]）。
 *
 * 本地估算按「中文 1.5 字符 / token、英文 4 字符 / token」加权，换一个模型的分词器
 * 就可能偏 ±20%。服务端每次都会回报这一轮请求实际吃了多少输入 token，
 * 拿它和**发送当时的估算**相除，得到一个按模型记的修正系数，之后的估算乘上它即可。
 *
 * 只修**乘性**偏差（分词器差异），不修加法项（工具定义、记忆注入等固定开销）。
 * 所以小样本不采纳：估算只有几千时，固定开销占比极大，算出的系数会虚高；
 * 到了几万 token 的量级固定开销就只占几个百分点，而自动压缩恰恰发生在这个量级。
 *
 * 纯函数，可直接单测。
 */
object TokenCalibration {

    /** 估算低于此值的样本不采纳（固定开销会把系数拉高）。 */
    const val MIN_SAMPLE_TOKENS = 8_000

    /** 系数夹在这个范围：超出基本是上游异常（错报 / 命中缓存口径不同），不该照单全收。 */
    const val MIN_FACTOR = 0.6f
    const val MAX_FACTOR = 1.6f

    /** 新样本权重：近期的内容构成（图片多少、中英文比例）更有代表性，但不让单次抖动说了算。 */
    private const val NEW_WEIGHT = 0.7f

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
        return if (previous == null) ratio else previous * (1 - NEW_WEIGHT) + ratio * NEW_WEIGHT
    }

    /** 把系数用到估算上；没有系数时原样返回。 */
    fun apply(estimate: Int, factor: Float?): Int =
        if (factor == null) estimate else (estimate * factor).toInt()
}
