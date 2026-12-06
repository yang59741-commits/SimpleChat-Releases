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
        listOf("你好", "请不要帮我生成一张贴纸", "解释如何生成一张图片", "我不想生成图片", "不要生成图片，只分析", "请解释如何生成图片", "怎么画一只猫？", "讨论生成图片的步骤", "Don't generate an image", "Explain how to draw a cat", "\"帮我画一只猫\"是什么意思", "> 生成一张图片", "```\n生成一张图片\n```").forEach {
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

    @Test fun `soft image cues recognize conversational requests while honoring negations`() {
        assertTrue(hasSoftImageCue("来一张拍立得"))
        assertTrue(hasSoftImageCue("做成贴纸"))
        assertTrue(hasSoftImageCue("好呀，再暖一点", hasRecentImage = true))
        assertFalse(hasSoftImageCue("好呀，再暖一点", hasRecentImage = false))
        assertFalse(hasSoftImageCue("不要画成贴纸", hasRecentImage = true))
        assertFalse(hasSoftImageCue("怎么画拍立得？", hasRecentImage = true))
    }

    @Test fun `enhanced tools assemble vault cards weather and options cleanly`() = runBlocking {
        val charImg1 = Attachment(Attachment.Kind.IMAGE, "char1.jpg", "image/jpeg", "AQID")
        val charImg2 = Attachment(Attachment.Kind.IMAGE, "char2.jpg", "image/jpeg", "BAUG")
        val card = VaultCard(
            id = "char-fu",
            kind = VaultCardKind.CHARACTER,
            name = "Fu",
            note = "暖色手账风外套",
            imageFiles = listOf("char1.jpg", "char2.jpg"),
        )
        var captured: ChatImageRequest? = null
        val tools = ChatImageTools.enhanced(
            userText = "帮我画一张 Fu 在雨夜散步的透明贴纸，不要水印",
            slots = mapOf(
                card.toolId to ChatImageReferenceSlot.VaultCardSlot(card.toolId, "角色卡:Fu", card) {
                    listOf(charImg1, charImg2)
                },
            ),
            hasRecentImage = false,
            weatherNoteProvider = { "小雨 16°C" },
            generate = { req ->
                captured = req
                ImageGeneration(id = "gen-1", prompt = req.prompt, image = image, status = ImageGenerationStatus.SUCCEEDED)
            },
        )
        val raw = tools.execute(
            "generate_image",
            """{"prompt":"雨夜漫步","sketch_note":"雨夜小巷里撑伞散步","reference_ids":["${card.toolId}"],"aspect_ratio":"3:4","transparent":true,"watermark":false,"include_weather":true}""",
        )
        assertEquals("succeeded", status(raw))
        val req = requireNotNull(captured)
        assertEquals(listOf(charImg1, charImg2), req.references)
        assertEquals(listOf("Fu"), req.vaultLabels)
        assertEquals("雨夜小巷里撑伞散步", req.sketchNote)
        assertEquals("1728x2304", req.options.effectiveSize)
        assertTrue(req.options.transparent)
        assertFalse(req.options.watermark)
        assertTrue(req.prompt.contains("图1-图2"))
        assertTrue(req.prompt.contains("Fu"))
        assertTrue(req.prompt.contains("小雨 16°C"))
    }

    @Test fun `enhanced tools inject anchor and delta dual references to prevent edit drift`() = runBlocking {
        val anchor = Attachment(Attachment.Kind.IMAGE, "i0.png", "image/png", "AQID", path = "image-history/i0.png")
        val prev = Attachment(Attachment.Kind.IMAGE, "i1.png", "image/png", "BAUG", path = "image-history/i1.png")
        var captured: ChatImageRequest? = null
        val tools = ChatImageTools.enhanced(
            userText = "把这张图的围巾改成红色",
            slots = mapOf(
                "img-prev" to ChatImageReferenceSlot.SingleImage("img-prev", "上一版图", prev, anchor = anchor),
            ),
            hasRecentImage = true,
            generate = { req ->
                captured = req
                ImageGeneration(id = "gen-2", prompt = req.prompt, image = prev, status = ImageGenerationStatus.SUCCEEDED)
            },
        )
        val raw = tools.execute("generate_image", """{"prompt":"把围巾改成红色","reference_id":"img-prev"}""")
        assertEquals("succeeded", status(raw))
        val req = requireNotNull(captured)
        assertEquals(listOf(anchor, prev), req.references)
        assertSame(anchor, req.anchorImage)
        assertTrue(req.prompt.contains("图1"))
        assertTrue(req.prompt.contains("图2"))
    }

    @Test fun `soft cue creates non-blocking pending confirmation without invoking paid api`() = runBlocking {
        var paidCalls = 0
        var pending: PendingImageProposal? = null
        val tools = ChatImageTools.enhanced(
            userText = "好呀，再暖一点",
            pricingModel = "doubao-seedream-5-5",
            slots = mapOf("last" to ChatImageReferenceSlot.SingleImage("last", "上一张", image)),
            hasRecentImage = true,
            proposalContext = Triple("conv-1", "msg-u", "msg-a"),
            generate = {
                paidCalls++
                ImageGeneration(id = "never", prompt = it.prompt, status = ImageGenerationStatus.SUCCEEDED)
            },
            onPendingProposal = { pending = it },
        )
        val raw = tools.execute("generate_image", """{"prompt":"色调再暖一点","sketch_note":"加一点晚霞暖光","reference_id":"last"}""")
        assertEquals("pending_confirmation", status(raw))
        assertEquals(0, paidCalls)
        val proposal = requireNotNull(pending)
        assertEquals("conv-1", proposal.sourceConversationId)
        assertEquals("msg-u", proposal.sourceMessageId)
        assertEquals("msg-a", proposal.replyMessageId)
        assertEquals("加一点晚霞暖光", proposal.sketchNote)
        assertEquals(28, proposal.estimatedCostFen)
    }

    @Test fun `enhanced edits require usable sources for generation and direction selection`() = runBlocking {
        val one = ChatImageReferenceSlot.SingleImage("one", "first", image)
        val two = one.copy(id = "two", attachment = image.copy(path = "other.png"))
        val card = VaultCard(id = "empty", name = "empty", kind = VaultCardKind.STYLE)
        val emptyCard = ChatImageReferenceSlot.VaultCardSlot(card.toolId, "empty", card) { emptyList() }
        for (directions in listOf(false, true)) {
            val delivered = mutableListOf<List<Attachment>>()
            fun tools(text: String, vararg slots: ChatImageReferenceSlot) = ChatImageTools.enhanced(
                text, slots.associateBy { it.id }, hasRecentImage = slots.isNotEmpty(),
                generate = { req ->
                    delivered.add(req.references)
                    ImageGeneration(prompt = req.prompt, status = ImageGenerationStatus.SUCCEEDED)
                },
                onDirectionProposal = { delivered.add(it.references) },
            )
            suspend fun invoke(tool: ChatImageTools, ref: String? = null): String {
                val args = if (directions) """"options":[{"title":"A","prompt":"p"}]""" else """"prompt":"p""""
                val refs = ref?.let { ""","reference_ids":["$it"]""" }.orEmpty()
                return status(tool.execute(if (directions) "propose_image_directions" else "generate_image", "{$args$refs}"))
            }
            val success = if (directions) "directions_proposed" else "succeeded"
            assertEquals("needs_reference", invoke(tools("修改这张图")))
            assertEquals("needs_reference", invoke(tools("修改这张图", one, two)))
            val withCard = tools("修改这张图", one, emptyCard)
            assertEquals("needs_reference", invoke(withCard, card.toolId))
            assertTrue(delivered.isEmpty())
            assertEquals(success, invoke(withCard))
            assertEquals(listOf(listOf(image)), delivered)
            assertEquals(success, invoke(tools("画一张新的海报", one)))
            assertTrue(delivered.last().isEmpty())
        }
    }

    @Test fun `each proposed direction retains vault notes and the actual edit reference indexes`() = runBlocking {
        val card = VaultCard(id = "style", name = "水彩", kind = VaultCardKind.STYLE, note = "冷色调")
        val original = image.copy(path = "original.png")
        val previous = image.copy(path = "previous.png")
        var proposal: ImageDirectionProposal? = null
        val tools = ChatImageTools.enhanced(
            userText = "帮我画一张头像", hasRecentImage = true,
            slots = mapOf(
                card.toolId to ChatImageReferenceSlot.VaultCardSlot(card.toolId, "水彩", card) { listOf(image) },
                "last" to ChatImageReferenceSlot.SingleImage("last", "上一张", previous, original),
            ),
            generate = { error("Unexpected generation") }, onDirectionProposal = { proposal = it },
        )
        val args = """{"reference_ids":["${card.toolId}","last"],"options":[{"title":"甲","prompt":"甲方案"},{"title":"乙","prompt":"乙方案"}]}"""
        assertEquals("directions_proposed", status(tools.execute("propose_image_directions", args)))
        val selected = requireNotNull(proposal)
        assertEquals(listOf(image, original, previous), selected.references)
        assertEquals(2, selected.options.size)
        selected.options.forEach {
            assertTrue(it.prompt.contains("冷色调"))
            assertTrue(it.prompt.contains("图2的原始"))
            assertTrue(it.prompt.contains("基于图3"))
            assertTrue(it.prompt.endsWith(it.title + "方案"))
        }
    }

    @Test fun `propose_image_directions publishes clickable direction sticky notes`() = runBlocking {
        var proposal: ImageDirectionProposal? = null
        val tools = ChatImageTools.enhanced(
            userText = "帮我画个新头像",
            slots = emptyMap(),
            hasRecentImage = false,
            proposalContext = Triple("conv-1", "msg-1", "reply-1"),
            generate = { error("must not call generate_image directly") },
            onDirectionProposal = { proposal = it },
        )
        for (invalid in listOf("""["unavailable"]""", """"bad"""", "[5]")) {
            val invalidArgs = """{"options":[{"title":"甲","prompt":"甲"}],"reference_ids":$invalid}"""
            assertEquals("rejected", status(tools.execute("propose_image_directions", invalidArgs)))
            assertNull(proposal)
        }
        val raw = tools.execute(
            "propose_image_directions",
            """{"options":[
                {"title":"暖光拍立得","summary":"窗边咖啡暖光氛围","prompt":"暖光拍立得头像","aspect_ratio":"1:1"},
                {"title":"水彩手账风","summary":"柔和淡彩纸纹质感","prompt":"水彩手账头像","aspect_ratio":"3:4","transparent":false}
            ]}""",
        )
        assertEquals("directions_proposed", status(raw))
        assertEquals("rejected", status(tools.execute("generate_image", """{"prompt":"立即生成"}""")))
        val delivered = requireNotNull(proposal)
        assertEquals(2, delivered.options.size)
        assertEquals("暖光拍立得", delivered.options[0].title)
        assertEquals("3:4", delivered.options[1].aspectRatio)
    }
}
