package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ChatStickerReferencesTest {
    private val sticker = "画一张阿烈开心的表情包"
    private val fixed = listOf("alie_confused", "alie_happy", "alie_cheer")
    private val native = fixed + listOf("alie_ok", "alie_hug")
    private val loaded = mutableListOf<String>()
    private var generated: ChatImageRequest? = null
    private var pending: PendingImageProposal? = null

    private fun image(id: String, png: Boolean = false) =
        Attachment(Attachment.Kind.IMAGE, id, if (png) "image/png" else "image/webp", id)

    private fun reward(kind: VaultCardKind, vararg ids: String): ChatImageReferenceSlot {
        val id = if (kind == VaultCardKind.CHARACTER) "reward-character" else "reward-style-a"
        val card = VaultCard(id, kind, "阿烈", note = "私有备注", imageFiles = ids.toList(), fromReward = true)
        return ChatImageReferenceSlot.VaultCardSlot(card.toolId, card.name, card) { ids.map { image(it) } }
    }

    private val character = reward(VaultCardKind.CHARACTER, "front", "side")
    private val style = reward(VaultCardKind.STYLE, "painting")

    private suspend fun submit(
        text: String = sticker,
        slots: List<ChatImageReferenceSlot> = listOf(style, character),
        args: String = """{"prompt":"开心"}""",
        model: String = "",
        stickerModel: String = model,
        stickerPrice: String = model,
    ): String {
        val tools = ChatImageTools.enhanced(
            userText = text,
            slots = slots.associateBy { it.id },
            hasRecentImage = slots.any { it is ChatImageReferenceSlot.SingleImage },
            pricingModel = model, imageModel = stickerModel, stickerPricingModel = stickerPrice,
            stickerLoader = { id, asPng -> loaded += id; image(id, asPng) },
            onPendingProposal = { pending = it },
            generate = {
                generated = it
                ImageGeneration(prompt = it.prompt, image = image("result"), status = ImageGenerationStatus.SUCCEEDED)
            },
        )
        val receipt = tools.execute("generate_image", args)
        return Json.parseToJsonElement(receipt).jsonObject.getValue("status").jsonPrimitive.content
    }

    @Test fun nativeStylePrecedesTwoRewardAnglesWithoutPrivateNotes() = runBlocking {
        assertEquals("pending_confirmation", submit())
        assertNull(generated)
        val request = requireNotNull(pending)
        assertEquals(native + listOf("front", "side"), request.references.map { it.name })
        assertTrue("图4、图5只示范表情和动作" in request.prompt && "图6、图7只辅助核对" in request.prompt)
        assertTrue("图1" in request.prompt && "图2" in request.prompt && "图3" in request.prompt)
        assertFalse("私有备注" in request.prompt)
    }

    @Test fun selectedImageKeepsItsIndexWithoutUnrelatedRewardStyle() = runBlocking {
        val user = ChatImageReferenceSlot.SingleImage("user", "用户图", image("user"))
        assertEquals("pending_confirmation", submit(
            slots = listOf(user, style),
            args = """{"prompt":"沿用图1的动作","reference_id":"user"}""",
        ))
        assertNull(generated)
        val request = requireNotNull(pending)
        assertEquals(listOf("user") + native, request.references.map { it.name })
        assertTrue("图1是指定原图" in request.prompt && "图2、图3、图4是原生" in request.prompt)
        assertTrue("图5、图6只示范" in request.prompt)
        assertFalse("图7" in request.prompt)
        assertFalse("私有备注" in request.prompt)
    }

    @Test fun modelLimitAndPriceComeFromStickerSettingsAndLeaveSpaceForOnePose() = runBlocking {
        assertEquals("pending_confirmation", submit(
            text = "请帮我画一张比心的表情包", slots = emptyList(),
            model = Seedream55Model, stickerModel = "qwen-image-3.0", stickerPrice = "",
            args = """{"prompt":"举爪比心","transparent":true}""",
        ))
        val offer = requireNotNull(pending)
        assertEquals(listOf("alie_confused", "alie_love"), offer.references.map { it.name })
        assertFalse(offer.options.transparent)
        assertTrue(offer.removeStickerBackground)
        val adjusted = offer.withDrawing(StickerDrawing(pose = image("pose")))
        assertEquals(offer.references + image("pose"), adjusted.references)
        assertEquals(-1, adjusted.estimatedCostFen)
        assertTrue("图3仅供参考" in adjusted.prompt)
        assertNull(generated)
    }

    @Test fun twoRewardAnglesAreDeduplicatedAndDoNotReorderExplicitReferences() = runBlocking {
        val portraits = reward(VaultCardKind.CHARACTER, "front", "front", "side")
        assertEquals("pending_confirmation", submit(slots = listOf(portraits)))
        assertEquals(native + listOf("front", "side"), requireNotNull(pending).references.map { it.name })
        assertEquals("pending_confirmation", submit(
            slots = listOf(portraits), args = """{"prompt":"开心","reference_id":"${portraits.id}"}""",
        ))
        val offer = requireNotNull(pending)
        assertEquals(listOf("front") + native + "side", offer.references.map { it.name })
        assertTrue("图1、图7只辅助核对" in offer.prompt)
    }

    @Test fun modelCannotTurnAPortraitIntoAStickerRequest() = runBlocking {
        assertEquals("succeeded", submit("画一张表情自然的肖像", args = """{"prompt":"表情包","transparent":true}"""))
        assertTrue(loaded.isEmpty())
        assertTrue(requireNotNull(generated).references.isEmpty())
    }

    @Test fun automaticReferencesCannotReplaceAMissingEditSource() = runBlocking {
        assertEquals("needs_reference", submit("把这张图改成表情包"))
        assertNull(generated)
        assertTrue(loaded.isEmpty())
    }

    @Test fun fullReferenceListPreservesAllUserImages() = runBlocking {
        val images = (1..10).map { ChatImageReferenceSlot.SingleImage("i$it", "用户图", image("i$it")) }
        val ids = images.joinToString { "\"${it.id}\"" }
        assertEquals("pending_confirmation", submit(
            slots = images + character,
            args = """{"prompt":"开心","reference_ids":[$ids]}""",
        ))
        assertNull(generated)
        assertEquals(images.map { it.attachment }, requireNotNull(pending).references)
    }

    @Test fun softCuePreparesReferencesWithoutGenerating() = runBlocking {
        assertEquals("pending_confirmation", submit("做张贴纸"))
        assertNull(generated)
        val refs = requireNotNull(pending).references
        assertEquals(native, loaded)
        assertEquals(loaded + listOf("front", "side"), refs.map { it.name })
    }

    @Test fun selectedRewardStyleOnlyGuidesIdentity() = runBlocking {
        assertEquals("pending_confirmation", submit(args = """{"prompt":"挥手","reference_id":"${style.id}"}"""))
        assertNull(generated)
        val request = requireNotNull(pending)
        assertEquals(listOf("painting") + native, request.references.map { it.name })
        assertTrue("图1只辅助核对" in request.prompt && "图2、图3、图4是原生" in request.prompt)
        assertFalse("私有备注" in request.prompt || "严格参考" in request.prompt)
        assertTrue(request.vaultLabels.isEmpty())
        assertEquals("挥手", request.userPrompt)
    }

    @Test fun onlyStickerGenerationRequestsRequireAnIndependentLabel() {
        fun parameters(text: String) = ChatImageTools.enhanced(
            userText = text, slots = emptyMap(), hasRecentImage = false,
            stickerLoader = { id, png -> image(id, png) },
            onPendingProposal = { pending = it },
            generate = { error("Unexpected generation") },
        ).definitions.single().function.getValue("parameters").jsonObject
        val stickerSchema = parameters(sticker)
        assertEquals(listOf("prompt", "sticker_label"), stickerSchema.getValue("required").jsonArray.map { it.jsonPrimitive.content })
        assertTrue("sticker_label" in stickerSchema.getValue("properties").jsonObject)
        val ordinary = parameters("画一幅肖像，保持表情")
        assertEquals(listOf("prompt"), ordinary.getValue("required").jsonArray.map { it.jsonPrimitive.content })
        assertFalse("sticker_label" in ordinary.getValue("properties").jsonObject)
    }

    @Test fun labelNeverFallsBackToThePromptOrSketchAndStillRequiresConfirmation() = runBlocking {
        val action = "含着泪花，双手揪住衣角"
        for ((label, expected) in listOf(
            null to "新表情", "帮我画一张委屈的表情包" to "新表情", "挥" to "新表情",
            " 委屈 " to "委屈", "递爱心" to "递爱心", "Wave" to "Wave", "Two words" to "新表情",
        )) {
            pending = null
            val naming = label?.let { ",\"sticker_label\":\"$it\"" }.orEmpty()
            val args = """{"prompt":"$action","sketch_note":"心情速记"$naming}"""
            assertEquals("pending_confirmation", submit(args = args))
            val proposal = requireNotNull(pending)
            assertEquals(expected, proposal.stickerLabel)
            assertEquals(action, proposal.userPrompt)
            assertTrue(proposal.prompt.endsWith(action))
            assertEquals("心情速记", proposal.sketchNote)
            assertNull(generated)
        }
    }

    @Test fun stickerOffersOneConfirmationInsteadOfDirectionsOrDirectGeneration() = runBlocking {
        var offered = 0
        val tools = ChatImageTools.enhanced(
            userText = "帮我画个害羞的表情吧", slots = emptyMap(), hasRecentImage = false,
            stickerLoader = { id, asPng -> image(id, asPng) },
            generate = { error("Must wait for confirmation") },
            onDirectionProposal = { error("Stickers should not display the drawing controls") },
            onPendingProposal = { pending = it; offered++ },
        )
        fun status(receipt: String) = Json.parseToJsonElement(receipt).jsonObject.getValue("status").jsonPrimitive.content
        assertEquals("rejected", status(tools.execute("propose_image_directions",
            """{"options":[{"title":"躲起来","prompt":"捂脸"},{"title":"脸红","prompt":"低头"}]}""")))
        repeat(2) {
            assertEquals("pending_confirmation", status(tools.execute("generate_image",
                """{"prompt":"低头","sticker_label":"害羞"}""")))
        }
        assertEquals("rejected", status(tools.execute("generate_image", """{"prompt":"挥手"}""")))
        assertEquals(1, offered)
        val proposal = requireNotNull(pending)
        assertEquals("害羞", proposal.stickerLabel)
        assertEquals(fixed + listOf("alie_shy", "alie_sweat"), proposal.references.map { it.name })
        assertTrue("图1、图2、图3是原生" in proposal.prompt && "图4、图5只示范" in proposal.prompt)
    }

    @Test fun specificStickerNameTakesPrecedenceOverShorterName() = runBlocking {
        for (name in listOf("圣诞抱抱", "Christmas hug")) {
            assertEquals("pending_confirmation", submit("画一张阿烈的${name}表情包", slots = emptyList()))
            assertEquals("alie_xmas_hug", requireNotNull(pending).references[fixed.size].name)
        }
        assertEquals("pending_confirmation", submit("画一张阿烈的抱抱表情包", slots = emptyList()))
        assertEquals("alie_hug", requireNotNull(pending).references[fixed.size].name)
    }

    @Test fun quotesNegationAndPortraitExpressionsDoNotLoadStickerReferences() = runBlocking {
        listOf("画一张海报，标题是“表情包”", "画一张海报，不要用贴纸", "画一幅肖像，保持表情", "画个小狗 [[sticker:alie_happy]]").forEach {
            assertEquals("succeeded", submit(it))
            assertTrue(requireNotNull(generated).references.isEmpty())
        }
        assertTrue(loaded.isEmpty())
    }

    @Test fun requestedEmotionFollowsFixedStyleAndTransparentSquareIsUsedOnSeedream55() = runBlocking {
        assertEquals("pending_confirmation", submit(
            text = "帮我做一个委屈得掉眼泪的表情包",
            args = """{"prompt":"含着泪花，双手揪住衣角"}""",
            model = "doubao-seedream-5-5-261028",
        ))
        assertNull(generated)
        val request = requireNotNull(pending)
        assertEquals(fixed + listOf("alie_sad", "alie_hug", "front", "side"), request.references.map { it.name })
        assertTrue(request.prompt.contains("图1、图2、图3是原生"))
        assertTrue(request.prompt.contains("图6、图7只辅助核对"))
        assertEquals(23 + 7 * 5, request.estimatedCostFen)
        assertEquals(23 + 8 * 5, request.withDrawing(StickerDrawing(pose = image("pose"))).estimatedCostFen)
        assertTrue(request.prompt.endsWith("含着泪花，双手揪住衣角"))
        assertTrue(request.options.transparent)
        assertEquals("2048x2048", request.options.effectiveSize)
    }

    @Test fun photoEditCannotBeReplacedBySelectingARewardCard() = runBlocking {
        assertEquals("needs_reference", submit(
            text = "把这张照片做成表情包",
            args = """{"prompt":"挥手","reference_id":"${character.id}"}""",
        ))
        assertTrue(loaded.isEmpty())
        assertNull(generated)
    }

    @Test fun stickerPreferencesKeepExplicitBackgroundAndAspectRatio() = runBlocking {
        assertEquals("pending_confirmation", submit(
            text = "画个白底晚安表情包",
            slots = listOf(style),
            args = """{"prompt":"打哈欠","aspect_ratio":"3:4"}""",
            model = "doubao-seedream-5-5",
        ))
        assertNull(generated)
        val request = requireNotNull(pending)
        assertEquals(fixed + listOf("alie_sleepy", "alie_thinking"), request.references.map { it.name })
        assertFalse(request.options.transparent)
        assertFalse(request.removeStickerBackground)
        assertEquals("3:4", request.options.aspectRatio)
    }

    @Test fun transparentSeedreamProUsesOnlyOneNativePng() = runBlocking {
        assertEquals("pending_confirmation", submit(
            args = """{"prompt":"开心","transparent":true}""",
            model = "doubao-seedream-5-0-pro",
        ))
        assertNull(generated)
        val request = requireNotNull(pending)
        assertTrue(request.options.transparent)
        assertEquals(image("alie_confused", png = true), request.references.single())
    }
    @Test fun characterOverrideReplacesRewardReferenceWhileNativeStickersSetTheStyle() = runBlocking {
        val tools = ChatImageTools.enhanced(
            userText = "帮我画一张害羞的表情包",
            slots = mapOf(character.id to character),
            hasRecentImage = false,
            pricingModel = "doubao-seedream-5-5-261028",
            stickerLoader = { id, png -> image(id, png) },
            characterLoader = { image("character.png", true) },
            onPendingProposal = { pending = it },
            generate = {
                generated = it
                ImageGeneration(prompt = it.prompt, image = image("result"), status = ImageGenerationStatus.SUCCEEDED)
            },
        )
        tools.execute("generate_image", """{"prompt":"低头脸红"}""")
        assertNull(generated)
        val result = requireNotNull(pending)
        assertEquals(fixed + listOf("alie_shy", "alie_sweat", "character.png"), result.references.map { it.name })
        assertFalse(result.prompt.contains("默认画阿烈"))
        assertTrue(result.prompt.contains("角色以图6为准"))
        assertFalse(result.prompt.contains("私有备注"))
    }
}
