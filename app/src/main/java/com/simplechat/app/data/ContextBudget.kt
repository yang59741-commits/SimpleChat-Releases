package com.simplechat.app.data

import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.anthropic.AnthropicRequest

/**
 * 某次发送前的完整上下文预算方案。
 *
 * 将模型总窗口拆分为：
 * - [outputReserve]：预留给模型输出与思考链的空间；
 * - [safetyMargin]：应对分词误差与工具/格式包装的安全余量；
 * - [inputCeiling]：可用输入上限（`effectiveWindow - outputReserve - safetyMargin`）；
 * - 三级触发线（附件裁剪 70% → 后台软压缩 78% → 发前硬保护 95%）。
 */
data class ContextBudgetPlan(
    val modelWindow: Int,
    val isKnownWindow: Boolean,
    val effectiveWindow: Int,
    val outputReserve: Int,
    val requestMaxTokens: Int?,
    val safetyMargin: Int,
    val inputCeiling: Int,
    val softCompactThreshold: Int,
    val hardGuardThreshold: Int,
    val attachmentPruneThreshold: Int,
    val pricingCliffWarning: Boolean,
)

/**
 * 上下文预算引擎：按模型窗口、用户档位（自动 / 手动 / 模型上限）与思考模式，
 * 计算实际工作窗口、输出预留、安全边际与三级压缩/保护阈值。
 *
 * 纯函数，没有任何 Android 依赖，可直接单测。
 */
object ContextBudget {

    /** 自动平衡档：根据模型窗口与已知性自动选择质量与成本最均衡的工作窗口。 */
    const val AUTO_CAP = 0

    /** 模型上限档：直接使用模型声明的完整窗口（超过 [PRICING_CLIFF_TOKENS] 时给出阶梯计价提示）。 */
    const val MODEL_MAX_CAP = -1

    /** 全局默认档位：自动平衡（[AUTO_CAP]）。 */
    const val DEFAULT_CAP = AUTO_CAP

    /** 手动预设档位（token）。 */
    val MANUAL_PRESETS: List<Int> = listOf(16_000, 32_000, 64_000, 96_000, 128_000, 192_000)

    /** 完整选项列表：自动 + 全部手动档位 + 模型上限。 */
    val CAP_OPTIONS: List<Int> = listOf(AUTO_CAP) + MANUAL_PRESETS + listOf(MODEL_MAX_CAP)

    /** 过渡期兼容别名；新代码请使用 [MANUAL_PRESETS] 或 [CAP_OPTIONS]。 */
    @Deprecated("Use MANUAL_PRESETS or CAP_OPTIONS")
    val CAP_PRESETS: List<Int> = MANUAL_PRESETS

    /** 自动软压缩线占 [ContextBudgetPlan.inputCeiling] 的比例（78%）。 */
    const val SOFT_COMPACT_RATIO = 0.78

    /** 发前硬保护线占 [ContextBudgetPlan.inputCeiling] 的比例（95%）。 */
    const val HARD_GUARD_RATIO = 0.95

    /** 历史大附件裁剪线占 [ContextBudgetPlan.inputCeiling] 的比例（70%）。 */
    const val ATTACHMENT_PRUNE_RATIO = 0.70

    /** 超过该窗口时多数主流模型进入长上下文阶梯高价区（200K）。 */
    const val PRICING_CLIFF_TOKENS = 200_000

    /** 最大输出 token 预设（`0` = 自动）。 */
    val MAX_OUTPUT_PRESETS: List<Int> = listOf(0, 4_096, 8_192, 16_384, 32_768, 65_536)

    /**
     * 自动模式下的工作窗口：兼顾长对话连贯性、上下文衰减（context rot）与调用成本。
     */
    fun autoWorkingWindow(modelWindow: Int, isKnownWindow: Boolean): Int = when {
        modelWindow <= 0 -> 32_000
        !isKnownWindow -> minOf(modelWindow, 32_000)
        modelWindow <= 36_000 -> modelWindow
        modelWindow <= 72_000 -> minOf(modelWindow, 48_000)
        modelWindow <= 140_000 -> 64_000
        else -> 96_000
    }

    /**
     * 根据模型窗口、窗口是否已确认与用户档位计算有效工作窗口。
     */
    fun effectiveWindow(modelWindow: Int, isKnownWindow: Boolean, cap: Int): Int = when {
        cap == AUTO_CAP -> autoWorkingWindow(modelWindow, isKnownWindow)
        cap == MODEL_MAX_CAP -> if (modelWindow > 0) modelWindow else ModelInfo.DEFAULT_CONTEXT_WINDOW
        cap > 0 -> if (modelWindow > 0) minOf(modelWindow, cap) else cap
        else -> autoWorkingWindow(modelWindow, isKnownWindow)
    }

    /**
     * 按模型声明上限约束用户偏好。发送时使用预算方案的 [ContextBudgetPlan.requestMaxTokens]。
     */
    fun effectiveMaxOutputTokens(model: ModelInfo, userMaxTokens: Int?): Int? {
        val requested = userMaxTokens?.takeIf { it > 0 } ?: return null
        val modelCap = model.maxOutputTokens.takeIf { it > 0 } ?: return requested
        return minOf(requested, modelCap)
    }

    /**
     * 保留自动和窗口内可用的预设，并补上当前模型和工作窗口允许的精确上限。
     */
    fun outputPresetsFor(model: ModelInfo, cap: Int = AUTO_CAP): List<Int> {
        val limit = plan(model, cap, userMaxTokens = MAX_OUTPUT_PRESETS.last()).outputReserve
        val filtered = MAX_OUTPUT_PRESETS.filter { it <= limit }
        return if (limit in filtered) filtered else filtered + limit
    }

    /**
     * 目标输出预留（未按窗口 35% 封顶前）：优先尊重用户设置的 `maxTokens`（经 [effectiveMaxOutputTokens] 封顶），
     * 否则思考模式 24K / 普通模式 8K，并受模型自身 `maxOutputTokens` 封顶。
     */
    fun defaultOutputReserve(
        model: ModelInfo,
        thinkingEnabled: Boolean,
        userMaxTokens: Int? = null,
    ): Int {
        val effectiveUser = effectiveMaxOutputTokens(model, userMaxTokens)
        if (effectiveUser != null) return effectiveUser
        val desired = if (thinkingEnabled) 24_000 else AnthropicRequest.DEFAULT_NATIVE_MAX_TOKENS
        val modelCap = model.maxOutputTokens.takeIf { it > 0 } ?: 65_536
        return desired.coerceAtMost(modelCap)
    }

    /** 生成完整的上下文预算方案。 */
    fun plan(
        model: ModelInfo,
        cap: Int = AUTO_CAP,
        thinkingEnabled: Boolean = false,
        userMaxTokens: Int? = null,
        requiresOutputLimit: Boolean = false,
    ): ContextBudgetPlan {
        val effective = effectiveWindow(model.contextWindow, model.isKnownWindow, cap)
        val safety = if (effective >= 4_096) {
            maxOf(1_024, (effective * 0.08).toInt())
        } else {
            (effective * 0.15).toInt()
        }
        val explicit = effectiveMaxOutputTokens(model, userMaxTokens)
        // 手动输出尽量保留，同时为输入留出空间。自动档才按窗口的 35% 封顶。
        val minimumInput = minOf(512, effective / 2)
        val maxOutput = (effective - safety - minimumInput).coerceAtLeast(1)
        val outReserve = if (explicit != null) {
            minOf(explicit, maxOutput)
        } else {
            val desired = if (requiresOutputLimit && thinkingEnabled) {
                minOf(
                    AnthropicRequest.DEFAULT_NATIVE_MAX_TOKENS_THINKING,
                    model.maxOutputTokens.takeIf { it > 0 } ?: Int.MAX_VALUE,
                )
            } else {
                defaultOutputReserve(model, thinkingEnabled)
            }
            minOf(desired, maxOutput, (effective * 0.35).toInt().coerceAtLeast(1))
        }
        val inputCeiling = effective - outReserve - safety
        return ContextBudgetPlan(
            modelWindow = model.contextWindow,
            isKnownWindow = model.isKnownWindow,
            effectiveWindow = effective,
            outputReserve = outReserve,
            requestMaxTokens = outReserve.takeIf { explicit != null || requiresOutputLimit },
            safetyMargin = safety,
            inputCeiling = inputCeiling,
            softCompactThreshold = compactThreshold(inputCeiling),
            hardGuardThreshold = (inputCeiling * HARD_GUARD_RATIO).toInt(),
            attachmentPruneThreshold = (inputCeiling * ATTACHMENT_PRUNE_RATIO).toInt(),
            pricingCliffWarning = effective > PRICING_CLIFF_TOKENS,
        )
    }

    fun compactionPlan(model: ModelInfo, compactMaxTokens: Int = 4_096): ContextBudgetPlan {
        val window = effectiveWindow(model.contextWindow, model.isKnownWindow, MODEL_MAX_CAP)
        val output = minOf(compactMaxTokens, (window * 0.35).toInt().coerceAtLeast(1))
        return plan(model, MODEL_MAX_CAP, userMaxTokens = output)
    }

    /**
     * 按压缩模型实际输入上限与分词密度计算单批压缩记录的最大字符数，
     * 避免小窗口模型被固定 16K 字符下限撑爆。
     */
    fun maxCompactionTranscriptChars(
        compactModel: ModelInfo,
        cjkTokensPerChar: Double,
        compactMaxTokens: Int = 4_096,
    ): Int {
        val compactPlan = compactionPlan(compactModel, compactMaxTokens)
        val perChar = (if (cjkTokensPerChar.isFinite()) cjkTokensPerChar else 0.75).coerceAtLeast(0.75)
        return (compactPlan.inputCeiling * 0.65 / perChar).toInt().coerceIn(1, 120_000)
    }

    /** 自动软压缩线：[inputCeiling] 的 78%。 */
    fun compactThreshold(inputCeiling: Int): Int =
        if (inputCeiling <= 0) 0 else (inputCeiling * SOFT_COMPACT_RATIO).toInt()

    /** 估算占用是否已经到达软压缩线（78%）。 */
    fun shouldCompact(usedTokens: Int, inputCeiling: Int): Boolean {
        val threshold = compactThreshold(inputCeiling)
        return threshold > 0 && usedTokens >= threshold
    }

    /** 估算占用是否已经到达发前硬保护线（95%）。 */
    fun shouldHardGuard(usedTokens: Int, inputCeiling: Int): Boolean {
        if (inputCeiling <= 0) return false
        val threshold = (inputCeiling * HARD_GUARD_RATIO).toInt()
        return threshold > 0 && usedTokens >= threshold
    }

    /** 估算占用是否已经到达大附件裁剪线（70%）。 */
    fun shouldPruneAttachments(usedTokens: Int, inputCeiling: Int): Boolean {
        if (inputCeiling <= 0) return false
        val threshold = (inputCeiling * ATTACHMENT_PRUNE_RATIO).toInt()
        return threshold > 0 && usedTokens >= threshold
    }

    /** 规范化档位值：接受 [AUTO_CAP]、[MODEL_MAX_CAP]，正数吸附到最近的 [MANUAL_PRESETS]。 */
    fun snapCap(cap: Int): Int = when {
        cap == AUTO_CAP -> AUTO_CAP
        cap == MODEL_MAX_CAP -> MODEL_MAX_CAP
        cap < 0 -> AUTO_CAP
        else -> MANUAL_PRESETS.minByOrNull { kotlin.math.abs(it - cap) } ?: AUTO_CAP
    }

    /** 兼容旧调用方的别名。 */
    @Deprecated("Use snapCap")
    fun snapToPreset(cap: Int): Int = snapCap(cap)

    /**
     * 旧版本 `context_cap_tokens`（150K / 300K / 450K / 600K）迁移到新版档位：
     * - `300_000`（旧默认）→ [AUTO_CAP]
     * - `<= 150_000`（旧最低）→ `128_000`
     * - `> 300_000`（旧高档）→ `192_000`
     */
    fun migrateLegacyCap(legacyCap: Int): Int = when {
        legacyCap <= 0 -> AUTO_CAP
        legacyCap == 300_000 -> AUTO_CAP
        legacyCap <= 150_000 -> 128_000
        legacyCap > 300_000 -> 192_000
        else -> AUTO_CAP
    }

    /** 过渡期兼容旧调用方：按新规则计算有效工作窗口。 */
    fun displayLimit(modelWindow: Int, cap: Int): Int =
        effectiveWindow(modelWindow, isKnownWindow = modelWindow > 0, cap = cap)
}
