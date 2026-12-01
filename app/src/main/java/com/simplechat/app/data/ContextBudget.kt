package com.simplechat.app.data

/**
 * 上下文预算：展示给用户的「最大上下文」与自动压缩线。
 *
 * 规则只有一条：**自动压缩线 = 展示上限 × 2/3**（展示上限 = 压缩线 × 3/2）。
 * 剩下的 1/3 是留给压缩请求本身的余量 —— 压缩要把被覆盖的那段历史整段发给模型，
 * 再加上提要输出；线定得太贴近窗口，压缩请求自己就会超出窗口。
 *
 * 展示上限不直接等于模型窗口：1M 窗口的模型并不值得每轮都带上几十万 token
 * （按全量输入计费，也没有主动缓存），所以取 `min(模型窗口, 用户设定的上限)`。
 *
 * 纯函数，没有任何 Android 依赖，可直接单测。
 */
object ContextBudget {

    /** 默认展示上限：对应压缩线 200K。 */
    const val DEFAULT_CAP = 300_000

    /** 设置里提供的展示上限档位（均为 3 的倍数的千位，压缩线是整数）。 */
    val CAP_PRESETS: List<Int> = listOf(150_000, 300_000, 450_000, 600_000)

    /** 压缩线占展示上限的比例分子 / 分母（2/3）。 */
    private const val THRESHOLD_NUM = 2
    private const val THRESHOLD_DEN = 3

    /**
     * 展示给用户的最大上下文。
     *
     * @param modelWindow 模型自己的窗口；≤ 0 视为未知，直接用 [cap]
     * @param cap 用户设定的上限；≤ 0 回落到 [DEFAULT_CAP]
     */
    fun displayLimit(modelWindow: Int, cap: Int): Int {
        val effectiveCap = if (cap > 0) cap else DEFAULT_CAP
        return if (modelWindow > 0) minOf(modelWindow, effectiveCap) else effectiveCap
    }

    /** 自动压缩线：展示上限的 2/3（先乘后除，避免整数除法先丢精度）。 */
    fun compactThreshold(limit: Int): Int =
        if (limit <= 0) 0 else (limit.toLong() * THRESHOLD_NUM / THRESHOLD_DEN).toInt()

    /** 估算占用是否已经到了压缩线。 */
    fun shouldCompact(usedTokens: Int, limit: Int): Boolean {
        val threshold = compactThreshold(limit)
        return threshold > 0 && usedTokens >= threshold
    }

    /** 设置里存了档位之外的值（旧版本 / 手改）时，吸附到最近的一档。 */
    fun snapToPreset(cap: Int): Int =
        CAP_PRESETS.minByOrNull { kotlin.math.abs(it - cap) } ?: DEFAULT_CAP
}
