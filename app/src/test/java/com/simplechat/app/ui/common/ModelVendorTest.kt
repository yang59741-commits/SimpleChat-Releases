package com.simplechat.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ModelVendorTest {

    @Test
    fun `all 9 monetwl cover gpt-image models resolve to OpenAI regardless of official or azure host`() {
        val coverModels = listOf(
            "gpt-image-2.6-sunburst-official",
            "gpt-image-2.6-flare-official",
            "gpt-image-2.6-sunburst-azure",
            "gpt-image-2.6-flare-azure",
            "gpt-image-2.5-sunburst-official",
            "gpt-image-2.5-flare-official",
            "gpt-image-2.5-sunburst-azure",
            "gpt-image-2.5-flare-azure",
            "gpt-image-2-official",
        )
        coverModels.forEach { id ->
            assertEquals("Expected OPENAI for $id", ModelVendor.OPENAI, ModelVendor.fromModelId(id))
        }
    }

    @Test
    fun `bytedance doubao and seedream cover and media models resolve to ByteDance`() {
        val ids = listOf(
            "doubao-seedream-5-5-261028",
            "doubao-seedream-5-0-pro-260628",
            "doubao-1-5-pro-32k",
            "seedream-5.5",
            "seed-tts-2.0-standard",
            "seedance-1-0-pro",
            "jimeng-3.0",
            "bytedance/seedream-4.5",
        )
        ids.forEach { id ->
            assertEquals("Expected BYTEDANCE for $id", ModelVendor.BYTEDANCE, ModelVendor.fromModelId(id))
        }
    }

    @Test
    fun `cloud deployment prefixes are stripped while vendor namespaces are honored`() {
        assertEquals(ModelVendor.OPENAI, ModelVendor.fromModelId("azure/gpt-image-2.6-sunburst-azure"))
        assertEquals(ModelVendor.OPENAI, ModelVendor.fromModelId("azure/openai/gpt-5"))
        assertEquals(ModelVendor.OPENAI, ModelVendor.fromModelId("openai/custom-alias"))
        assertEquals(ModelVendor.GOOGLE, ModelVendor.fromModelId("google/gemini-2.5-pro"))
        assertEquals(ModelVendor.GOOGLE, ModelVendor.fromModelId("vertex/google/imagen-3.0-generate-002"))
        assertEquals(ModelVendor.GOOGLE, ModelVendor.fromModelId("models/gemini-2.5-flash"))
        assertEquals(ModelVendor.ANTHROPIC, ModelVendor.fromModelId("bedrock/anthropic/claude-opus-4-6"))
        assertEquals(ModelVendor.ANTHROPIC, ModelVendor.fromModelId("bedrock/anthropic.claude-3-5-sonnet-20241022-v2:0"))
        assertEquals(ModelVendor.BLACK_FOREST_LABS, ModelVendor.fromModelId("black-forest-labs/FLUX.1-pro"))
        assertEquals(ModelVendor.BLACK_FOREST_LABS, ModelVendor.fromModelId("bfl/flux-kontext-max"))
        assertEquals(ModelVendor.META, ModelVendor.fromModelId("meta-llama/Llama-3.3-70B-Instruct"))
        assertEquals(ModelVendor.XAI, ModelVendor.fromModelId("x-ai/grok-4.6"))
        assertEquals(ModelVendor.ZHIPU, ModelVendor.fromModelId("z-ai/glm-5.3"))
    }

    @Test
    fun `major chat and image vendors resolve across relays and case variations`() {
        val cases = mapOf(
            "gpt-6.2-sol" to ModelVendor.OPENAI,
            "GPT-4o-mini" to ModelVendor.OPENAI,
            "chatgpt-4o-latest" to ModelVendor.OPENAI,
            "dall-e-3" to ModelVendor.OPENAI,
            "dalle3" to ModelVendor.OPENAI,
            "sora-2" to ModelVendor.OPENAI,
            "o1" to ModelVendor.OPENAI,
            "o3-mini" to ModelVendor.OPENAI,
            "o4-mini-2025-04-16" to ModelVendor.OPENAI,
            "monetwl/gpt-image-2.6-sunburst-official" to ModelVendor.OPENAI,
            "gemini-2.5-pro" to ModelVendor.GOOGLE,
            "imagen-4.0-ultra" to ModelVendor.GOOGLE,
            "veo-3.0-generate" to ModelVendor.GOOGLE,
            "gemma-3-27b" to ModelVendor.GOOGLE,
            "claude-sonnet-4-6" to ModelVendor.ANTHROPIC,
            "deepseek-flash" to ModelVendor.DEEPSEEK,
            "deepseek-r1-distill-qwen-32b" to ModelVendor.DEEPSEEK,
            "qwen3.8-max" to ModelVendor.ALIBABA,
            "qwen-image-plus" to ModelVendor.ALIBABA,
            "qwq-32b" to ModelVendor.ALIBABA,
            "wanx2.1-t2i-turbo" to ModelVendor.ALIBABA,
            "wan-2.2" to ModelVendor.ALIBABA,
            "glm-5.3-flash" to ModelVendor.ZHIPU,
            "chatglm3-6b" to ModelVendor.ZHIPU,
            "cogview-4" to ModelVendor.ZHIPU,
            "kimi-k3" to ModelVendor.MOONSHOT,
            "moonshot-v1-128k" to ModelVendor.MOONSHOT,
            "grok-4.6" to ModelVendor.XAI,
            "flux-1.1-pro" to ModelVendor.BLACK_FOREST_LABS,
            "minimax-m3" to ModelVendor.MINIMAX,
            "abab6.5s-chat" to ModelVendor.MINIMAX,
            "hunyuan-turbos" to ModelVendor.TENCENT,
            "hy4-preview" to ModelVendor.TENCENT,
            "hy3" to ModelVendor.TENCENT,
            "mimo-v2.5-pro" to ModelVendor.XIAOMI,
            "llama-3.3-70b" to ModelVendor.META,
            "midjourney-v6.1" to ModelVendor.MIDJOURNEY,
            "mj-v6" to ModelVendor.MIDJOURNEY,
            "ideogram-v3" to ModelVendor.IDEOGRAM,
            "recraft-v3" to ModelVendor.RECRAFT,
            "sdxl-turbo" to ModelVendor.STABILITY,
            "sd3.5-large" to ModelVendor.STABILITY,
            "stable-diffusion-3" to ModelVendor.STABILITY,
        )
        cases.forEach { (id, expected) ->
            assertEquals("Expected $expected for $id", expected, ModelVendor.fromModelId(id))
        }
    }

    @Test
    fun `short tokens do not false-match unrelated model names`() {
        val mustNotMatchOpenAi = listOf(
            "pro3",
            "photo1",
            "audio4",
            "video1",
            "mimo-v2-flash",
            "custom-o3-wrapper",
        )
        mustNotMatchOpenAi.forEach { id ->
            val resolved = ModelVendor.fromModelId(id)
            assertEquals(
                "Unexpected match $resolved for $id",
                if (id.startsWith("mimo")) ModelVendor.XIAOMI else ModelVendor.UNKNOWN,
                resolved,
            )
        }
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId("wang-chat"))
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId("influx-v2"))
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId("veolia-assistant"))
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId("soraya-chat"))
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId("phy3-model"))
    }

    @Test
    fun `unknown blank and opaque endpoint ids honor fallback cleanly`() {
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId(null))
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId(""))
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId("   "))
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId("azure/"))
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId("monetwl/vip-cover-v1"))
        assertEquals(ModelVendor.UNKNOWN, ModelVendor.fromModelId("ep-20250412123456-abcde"))
        assertEquals(
            ModelVendor.BYTEDANCE,
            ModelVendor.fromModelId("ep-20250412123456-abcde", fallback = ModelVendor.BYTEDANCE),
        )
        assertEquals(
            ModelVendor.BYTEDANCE,
            ModelVendor.fromModelId("", fallback = ModelVendor.BYTEDANCE),
        )
    }

    @Test
    fun `every vendor enum entry has a valid icon vector`() {
        ModelVendor.entries.forEach { vendor ->
            assertNotNull("Missing icon for $vendor", ModelVendorIcons.iconFor(vendor))
        }
    }
}
