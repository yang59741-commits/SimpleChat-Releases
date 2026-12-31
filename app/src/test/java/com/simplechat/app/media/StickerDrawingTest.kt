package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerDrawingTest {
    private val action = "双手举起一颗星星"
    private fun image(name: String, png: Boolean = false) =
        Attachment(Attachment.Kind.IMAGE, name, if (png) "image/png" else "image/webp", name)

    private suspend fun suggested(appearance: Attachment? = null, model: String = Seedream55Model) =
        prepareSuggestedSticker(
            label = "开心", action = action, context = Triple("chat", "user", "reply"), model = model,
            loadSticker = { id, png -> image(id, png) }, loadCharacter = { appearance }, vault = null,
        )

    private suspend fun requested(
        images: List<ChatImageReferenceSlot.SingleImage>,
        model: String = Seedream55Model,
    ): PendingImageProposal {
        var pending: PendingImageProposal? = null
        val tools = ChatImageTools.enhanced(
            userText = "帮我画一张开心的表情包", slots = images.associateBy { it.id },
            hasRecentImage = images.isNotEmpty(), pricingModel = model,
            stickerLoader = { id, png -> image(id, png) },
            characterLoader = { if (images.isNotEmpty()) error("Explicit images must take priority") else null },
            onPendingProposal = { pending = it }, generate = { error("Must wait for confirmation") },
        )
        val ids = images.joinToString { "\"${it.id}\"" }
        val receipt = tools.execute(
            "generate_image",
            """{"prompt":"$action","sticker_label":"开心","transparent":true,"reference_ids":[$ids]}""",
        )
        assertEquals("pending_confirmation", Json.parseToJsonElement(receipt).jsonObject.getValue("status").jsonPrimitive.content)
        return requireNotNull(pending)
    }

    @Test fun suggestedStickerDefaultsAreRecoverableAfterRepeatedEdits() = runBlocking {
        val original = suggested()
        assertEquals(listOf("alie_confused", "alie_happy", "alie_cheer", "alie_ok", "alie_hug"), original.references.map { it.name })
        assertTrue("原生聊天表情" in original.prompt && "蜡笔" in original.prompt)
        assertTrue(original.options.transparent)
        assertEquals(48, original.estimatedCostFen)
        val edit = StickerDrawing(StickerDesign(stylePrompt = "蓝色水彩"), pose = image("pose"), posePrompt = "向左看")
        val first = original.withDrawing(edit)
        assertEquals(first, first.withDrawing(edit))
        assertEquals(original, first.withDrawing(StickerDrawing()))
        val changed = first.withDrawing(StickerDrawing(StickerDesign(stylePrompt = "复古像素")))
        assertTrue(changed.references.isEmpty())
        assertTrue("复古像素" in changed.prompt && action in changed.prompt)
        assertFalse("蜡笔" in changed.prompt || "原生聊天表情" in changed.prompt)
        assertFalse("蓝色水彩" in changed.prompt || "向左看" in changed.prompt)
        assertEquals(23, changed.estimatedCostFen)
        assertEquals(original.id, changed.id)
        assertEquals(original.userPrompt, changed.userPrompt)
        assertEquals(original.replyMessageId, changed.replyMessageId)
    }

    @Test fun editsThatKeepTheBackgroundAreReversibleAndDisableBothKindsOfExtraction() = runBlocking {
        val original = suggested()
        val adjusted = original.adjustSticker(StickerDrawing(posePrompt = "保留背景"))
        assertFalse(adjusted.options.transparent)
        assertFalse(adjusted.removeStickerBackground)
        val restored = adjusted.adjustSticker(StickerDrawing())
        assertTrue(restored.options.transparent)
        assertTrue(restored.removeStickerBackground)
        assertTrue(prefersTransparentSticker("不要白底，帮我去掉背景"))
        assertFalse(prefersTransparentSticker("keep the background"))
        assertFalse(original.withDrawing(StickerDrawing(StickerDesign(stylePrompt = "黑底"))).removeStickerBackground)
    }

    @Test fun explicitColorsAndOriginalBackgroundOverrideTheWhitePaperFallbackWithoutExposingTheChat() = runBlocking {
        for (instruction in listOf("蓝底", "深蓝色背景", "保留原图背景", "背景用粉色", "blue background", "keep the original background")) {
            val offer = prepareSuggestedSticker(
                "挥手", "笑着挥手", Triple("c", "u", "a"), "",
                loadSticker = { id, _ -> image(id) }, loadCharacter = null, vault = null,
                userRequest = "我想要一张挥手表情，$instruction",
            )
            assertFalse(instruction, offer.removeStickerBackground)
            assertTrue(instruction, instruction in offer.prompt)
            assertFalse("用纯白底" in offer.prompt || "无场景" in offer.prompt || "我想要" in offer.prompt)
            val adjusted = suggested().adjustSticker(StickerDrawing(posePrompt = instruction))
            assertFalse(adjusted.options.transparent || adjusted.removeStickerBackground)
        }
        for (instruction in listOf("不要蓝底", "不保留原图背景", "去掉深蓝色背景", "without a blue background", "remove the white background")) {
            assertTrue(instruction, prefersTransparentSticker(instruction))
        }
        assertEquals("蓝底", stickerBackground("不要白底，改用蓝底"))
    }

    @Test fun templateReplacesTheGlobalCharacterAndNativeStyleWhilePoseOnlyGuidesComposition() = runBlocking {
        val original = suggested(image("shared-avatar"))
        val design = StickerDesign(name = "local-name", character = image("subject"), style = image("wash"))
        val result = original.withDrawing(StickerDrawing(design, image("pose"), "主体占画面一半"))
        assertEquals(listOf("wash", "subject", "pose"), result.references.map { it.name })
        assertTrue("图1只提供画风" in result.prompt)
        assertTrue("角色以图2为准" in result.prompt)
        assertTrue("图3仅供参考" in result.prompt && "动作姿势" in result.prompt && "画面占位" in result.prompt)
        assertTrue("不沿用其中的角色" in result.prompt && "主体占画面一半" in result.prompt)
        assertFalse("local-name" in result.prompt || "默认画阿烈" in result.prompt || "蜡笔" in result.prompt)
        assertEquals(38, result.estimatedCostFen)
    }

    @Test fun explicitSubjectAndEditAnchorsKeepTheirOrderAheadOfStyleAndPose() = runBlocking {
        val slot = ChatImageReferenceSlot.SingleImage("last", "上一版", image("last"), anchor = image("original"))
        val second = ChatImageReferenceSlot.SingleImage("detail", "细节图", image("detail"))
        val proposal = requested(listOf(slot, second))
        val design = StickerDesign(character = image("template-character"), style = image("ink"))
        val edited = proposal.withDrawing(StickerDrawing(design, pose = image("pose")))
        assertEquals(listOf("original", "last", "detail", "ink", "pose"), edited.references.map { it.name })
        assertEquals(slot.anchor, edited.anchorImage)
        assertTrue("图1" in edited.prompt && "图2" in edited.prompt)
        assertTrue("图4只提供画风" in edited.prompt && "图5仅供参考" in edited.prompt)
        assertFalse("默认画阿烈" in edited.prompt)
        assertEquals(48, edited.estimatedCostFen)
        assertEquals(proposal, edited.withDrawing(StickerDrawing()))
    }

    @Test fun promptOnlyPoseRetainsNativeStyleAndUnknownGatewayPrice() = runBlocking {
        val original = suggested(model = "")
        val edited = original.withDrawing(StickerDrawing(posePrompt = "抬头，主体占满画面"))
        assertEquals(original.references, edited.references)
        assertTrue("蜡笔" in edited.prompt && "抬头，主体占满画面" in edited.prompt)
        assertFalse("重新设计动作" in edited.prompt)
        assertFalse("身体只到腰部" in edited.prompt)
        assertEquals(-1, edited.estimatedCostFen)
    }

    @Test fun oneTimeEditsStayOnThePendingProposalAndCanBeReplaced() = runBlocking {
        val proposal = suggested()
        val drawing = StickerDrawing(pose = image("pose"), posePrompt = "全身像")
        val adjusted = proposal.adjustSticker(drawing)
        assertEquals(drawing, adjusted.stickerPlan?.adjustment)
        assertEquals(null, proposal.stickerPlan?.adjustment)
        assertEquals("pose", adjusted.references.last().name)
        assertFalse("身体只到腰部" in adjusted.prompt)
        val cleared = adjusted.adjustSticker(StickerDrawing())
        assertEquals(proposal.references, cleared.references)
        assertEquals(proposal.prompt, cleared.prompt)
    }

    @Test fun tooManyExplicitInputsRejectTheEditWithoutDroppingUserImages() = runBlocking {
        val inputs = (1 until MediaApi.MAX_REFERENCES).map {
            ChatImageReferenceSlot.SingleImage("user-$it", "原图", image("user-$it"))
        }
        val proposal = requested(inputs)
        val withPose = proposal.withDrawing(StickerDrawing(pose = image("pose")))
        assertEquals(inputs.map { it.attachment } + image("pose"), withPose.references)
        val error = assertThrows(AppTextException::class.java) {
            withPose.withDrawing(StickerDrawing(StickerDesign(style = image("style")), image("pose")))
        }
        assertEquals(R.string.media_err_too_many_references, error.text.resId)
        assertEquals(MediaApi.MAX_REFERENCES, withPose.references.size)
    }

    @Test fun singlePngModelCannotReplaceAnExplicitSubjectWithAPose() = runBlocking {
        val user = ChatImageReferenceSlot.SingleImage("user", "原图", image("user", png = true))
        val proposal = requested(listOf(user), model = "doubao-seedream-5-0-pro")
        val error = assertThrows(AppTextException::class.java) {
            proposal.withDrawing(StickerDrawing(pose = image("pose", png = true)))
        }
        assertEquals(R.string.media_err_transparent_reference, error.text.resId)
        assertEquals(listOf(user.attachment), proposal.references)
    }

    @Test fun singlePngModelRejectsEditsWithNoRemainingImageOrUnsupportedFormat() = runBlocking {
        val proposal = requested(emptyList(), model = "doubao-seedream-5-0-pro")
        assertEquals("image/png", proposal.references.single().mime)
        for (design in listOf(StickerDesign(stylePrompt = "水彩"), StickerDesign(style = image("webp")))) {
            val error = assertThrows(AppTextException::class.java) { proposal.withDrawing(StickerDrawing(design)) }
            assertEquals(R.string.media_err_transparent_reference, error.text.resId)
        }
    }
}
