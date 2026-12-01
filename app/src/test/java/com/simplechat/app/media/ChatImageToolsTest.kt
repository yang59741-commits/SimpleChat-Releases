package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ChatImageToolsTest {
    private val image = Attachment(Attachment.Kind.IMAGE, "private-photo.png", "image/png", "private-base64", path = "private/path.png")
    private fun status(result: String) = Json.parseToJsonElement(result).jsonObject.getValue("status").jsonPrimitive.content

    @Test fun `only direct unquoted image requests authorize generation`() {
        listOf("帮我画一只猫", "生成一张角色立绘", "请修改这张图", "把这张图背景换成夜晚", "Draw a cat", "Please generate an image of mountains", "Edit this picture").forEach {
            assertTrue(it, permitsImageGeneration(it))
        }
        listOf("你好", "不要生成图片，只分析", "请解释如何生成图片", "怎么画一只猫？", "讨论生成图片的步骤", "Don't generate an image", "Explain how to draw a cat", "\"帮我画一只猫\"是什么意思", "> 生成一张图片", "```\n生成一张图片\n```").forEach {
            assertFalse(it, permitsImageGeneration(it))
        }
    }

    @Test fun `local editing instructions need an existing reference`() {
        listOf("保留人物，把背景换成雪山", "把背景换成夜晚，人物保持不变", "服装改为白色", "Change the background to snow").forEach {
            assertTrue(it, requestsImageEdit(it))
            assertFalse(it, permitsImageGeneration(it))
            assertTrue(it, permitsImageGeneration(it, hasReference = true))
        }
        assertFalse(requestsImageEdit("画一只猫"))
        assertTrue(requestsImageEdit("请修改这张图"))
        assertTrue(requestsImageEdit("参考刚才的图，画一张雪山背景的图"))
        listOf("不要修改这张图", "分析背景应该怎么修改", "\"把背景换成雪山\"是什么意思").forEach {
            assertFalse(it, requestsImageEdit(it))
            assertFalse(it, permitsImageGeneration(it, hasReference = true))
        }
    }

    @Test fun `drawing from the discussed character setting is an explicit request`() {
        assertTrue(permitsImageGeneration("按我们刚才讨论的设定，画一张角色立绘"))
        assertTrue(permitsImageGeneration("根据上面的描述帮我画一只猫"))
        assertFalse(permitsImageGeneration("解释如何根据设定画一张角色立绘"))
    }

    @Test fun `negative visual constraints do not negate the requested image action`() {
        listOf("画一只猫，不要水印", "生成一张海报，不要文字", "Draw a cat. Do not add a watermark.",
            "保留人物，把背景换成雪山，不要水印").forEach {
            assertTrue(it, permitsImageGeneration(it, hasReference = true))
        }
        listOf("不要画猫", "不要生成图片", "不用修改图片", "Don't generate an image", "Do not edit this picture").forEach {
            assertFalse(it, permitsImageGeneration(it, hasReference = true))
        }
    }

    @Test fun `tool definitions permit local edit wording only with allowed images`() {
        assertTrue(ChatImageTools("把背景换成夜晚", emptyMap()) { _, _ -> error("must not execute") }.definitions.isEmpty())
        assertEquals(1, ChatImageTools("把背景换成夜晚", mapOf("allowed" to image)) { _, _ -> error("not called") }.definitions.size)
    }

    @Test fun `reference allowlist rejects external fields and ambiguous candidates`() = runBlocking {
        var generated = 0
        val tools = ChatImageTools("修改这张图", mapOf("first" to image, "second" to image)) { _, _ ->
            generated++; ImageGeneration(prompt = "p")
        }
        assertEquals("rejected", status(tools.execute("generate_image", """{"prompt":"p","reference_id":"private/path.png"}""")))
        assertEquals("rejected", status(tools.execute("generate_image", """{"prompt":"p","url":"https://example.com"}""")))
        assertEquals("needs_reference", status(tools.execute("generate_image", """{"prompt":"p"}""")))
        assertEquals(0, generated)
        assertFalse(tools.policy.contains(image.data))
        assertFalse(tools.policy.contains(image.path!!))
    }

    @Test fun `one reference is resolved locally and repeated call never generates twice`() = runBlocking {
        var generated = 0
        val tools = ChatImageTools("修改这张图", mapOf("allowed" to image)) { prompt, reference ->
            generated++; assertSame(image, reference)
            ImageGeneration(id = "generation", prompt = prompt, image = image, status = ImageGenerationStatus.SUCCEEDED)
        }
        val first = tools.execute("generate_image", """{"prompt":"blue background"}""")
        assertEquals("succeeded", status(first))
        assertEquals(first, tools.execute("generate_image", """{"prompt":"blue background","reference_id":"allowed"}"""))
        assertEquals("rejected", status(tools.execute("generate_image", """{"prompt":"new image"}""")))
        assertEquals(1, generated)
        assertFalse(first.contains(image.data))
        assertFalse(first.contains(image.path!!))
    }

    @Test fun `failed or cancelled generation cannot implicitly retry in the same turn`() = runBlocking {
        for (cancel in listOf(false, true)) {
            var generated = 0
            val tools = ChatImageTools("画一张图", emptyMap()) { _, _ ->
                generated++
                if (cancel) throw CancellationException("stop") else error("private key")
            }
            try {
                val response = tools.execute("generate_image", """{"prompt":"p"}""")
                assertFalse(cancel)
                assertEquals("failed", status(response))
                assertFalse(response.contains("private key"))
            } catch (_: CancellationException) { assertTrue(cancel) }
            tools.execute("generate_image", """{"prompt":"p"}""")
            assertEquals(1, generated)
        }
    }

    @Test fun `unauthorized turn exposes no schema and cannot execute direct dispatch`() = runBlocking {
        val tools = ChatImageTools("分析这张图", mapOf("allowed" to image)) { _, _ -> error("must not execute") }
        assertTrue(tools.definitions.isEmpty())
        assertEquals("rejected", status(tools.execute("generate_image", """{"prompt":"p"}""")))
    }
}
