package com.simplechat.app.ui.common

/**
 * AI model company/vendor identifier resolved purely from a model ID.
 *
 * Intentionally relay-agnostic: gateway/proxy hosts (e.g. Monetwl, OpenCode Go, OneAPI)
 * and cloud deployment prefixes (`azure/`, `vertex/`, `bedrock/`) are never treated as
 * the model's vendor.
 */
internal enum class ModelVendor(val label: String) {
    OPENAI("OpenAI"),
    BYTEDANCE("ByteDance"),
    GOOGLE("Google"),
    ANTHROPIC("Anthropic"),
    DEEPSEEK("DeepSeek"),
    ALIBABA("Alibaba"),
    ZHIPU("Zhipu"),
    MOONSHOT("Moonshot"),
    XAI("xAI"),
    BLACK_FOREST_LABS("Black Forest Labs"),
    MINIMAX("MiniMax"),
    TENCENT("Tencent"),
    XIAOMI("Xiaomi"),
    META("Meta"),
    MIDJOURNEY("Midjourney"),
    IDEOGRAM("Ideogram"),
    RECRAFT("Recraft"),
    STABILITY("Stability AI"),
    UNKNOWN("Model"),
    ;

    companion object {
        private val CLOUD_PREFIXES = setOf("azure", "vertex", "bedrock", "models")

        private val NAMESPACE_MAP = mapOf(
            "openai" to OPENAI,
            "bytedance" to BYTEDANCE,
            "bytedance-seed" to BYTEDANCE,
            "doubao" to BYTEDANCE,
            "google" to GOOGLE,
            "google-deepmind" to GOOGLE,
            "deepmind" to GOOGLE,
            "anthropic" to ANTHROPIC,
            "deepseek" to DEEPSEEK,
            "deepseek-ai" to DEEPSEEK,
            "qwen" to ALIBABA,
            "alibaba" to ALIBABA,
            "alibaba-cloud" to ALIBABA,
            "aliyun" to ALIBABA,
            "tongyi" to ALIBABA,
            "zhipu" to ZHIPU,
            "zhipuai" to ZHIPU,
            "z-ai" to ZHIPU,
            "thudm" to ZHIPU,
            "moonshot" to MOONSHOT,
            "moonshotai" to MOONSHOT,
            "kimi" to MOONSHOT,
            "x-ai" to XAI,
            "xai" to XAI,
            "black-forest-labs" to BLACK_FOREST_LABS,
            "bfl" to BLACK_FOREST_LABS,
            "minimax" to MINIMAX,
            "tencent" to TENCENT,
            "hunyuan" to TENCENT,
            "xiaomi" to XIAOMI,
            "mimo" to XIAOMI,
            "meta" to META,
            "meta-llama" to META,
            "midjourney" to MIDJOURNEY,
            "ideogram" to IDEOGRAM,
            "ideogram-ai" to IDEOGRAM,
            "recraft" to RECRAFT,
            "recraft-ai" to RECRAFT,
            "stability" to STABILITY,
            "stabilityai" to STABILITY,
            "stability-ai" to STABILITY,
        )

        private val MODEL_RULES: List<Pair<Regex, ModelVendor>> = listOf(
            Regex("""(?:^|[^a-z0-9])deepseek""") to DEEPSEEK,
            Regex("""(?:^|[^a-z0-9])(?:gpt(?:-[a-z0-9]|[3456])|chatgpt|dall-?e|sora(?:$|[-_.\d]))|^o[134](?:$|[^a-z0-9])""") to OPENAI,
            Regex("""(?:^|[^a-z0-9])(?:doubao|seedream|seed-|seedance|jimeng)""") to BYTEDANCE,
            Regex("""(?:^|[^a-z0-9])(?:gemini|imagen|gemma|veo(?:$|[-_.\d]))""") to GOOGLE,
            Regex("""(?:^|[^a-z0-9])claude""") to ANTHROPIC,
            Regex("""(?:^|[^a-z0-9])(?:qwen|qwq|wanx|wan[-_.\d])""") to ALIBABA,
            Regex("""(?:^|[^a-z0-9])(?:chatglm|glm(?:$|[-_.\d])|cogview)""") to ZHIPU,
            Regex("""(?:^|[^a-z0-9])(?:kimi|moonshot)""") to MOONSHOT,
            Regex("""(?:^|[^a-z0-9])grok""") to XAI,
            Regex("""(?:^|[^a-z0-9])flux(?:$|[-_.\d])""") to BLACK_FOREST_LABS,
            Regex("""(?:^|[^a-z0-9])(?:minimax|abab(?:$|[-_.\d]))""") to MINIMAX,
            Regex("""(?:^|[^a-z0-9])(?:hunyuan|hy[34](?:$|[^a-z0-9]))""") to TENCENT,
            Regex("""(?:^|[^a-z0-9])mimo(?:$|[-_.\d])""") to XIAOMI,
            Regex("""(?:^|[^a-z0-9])(?:code)?llama""") to META,
            Regex("""(?:^|[^a-z0-9])(?:midjourney|mj[-_.])""") to MIDJOURNEY,
            Regex("""(?:^|[^a-z0-9])ideogram""") to IDEOGRAM,
            Regex("""(?:^|[^a-z0-9])recraft""") to RECRAFT,
            Regex("""(?:^|[^a-z0-9])(?:stable-diffusion|sdxl|sd3(?:$|[-_.\d]))""") to STABILITY,
        )

        internal fun fromModelId(
            modelId: String?,
            fallback: ModelVendor = UNKNOWN,
        ): ModelVendor {
            val normalized = modelId?.trim()?.lowercase().orEmpty()
            if (normalized.isEmpty()) return fallback

            val segments = normalized
                .split('/')
                .filter(String::isNotEmpty)
                .dropWhile { it in CLOUD_PREFIXES }
            if (segments.isEmpty()) return fallback

            for (index in 0 until segments.lastIndex) {
                val segment = segments[index]
                if (segment in CLOUD_PREFIXES) continue
                NAMESPACE_MAP[segment]?.let { return it }
            }

            val slug = segments.last()
            for ((pattern, vendor) in MODEL_RULES) {
                if (pattern.containsMatchIn(slug)) return vendor
            }
            return fallback
        }
    }
}
