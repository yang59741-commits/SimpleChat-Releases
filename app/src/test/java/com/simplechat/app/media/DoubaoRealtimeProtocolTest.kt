package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemorySelection
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.MessageStatus
import com.simplechat.app.ui.chat.UiMessage
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DoubaoRealtimeProtocolTest {

    @Test
    fun `session create matches seeduplex 1_2_6_1 contract and inherits normal chat speaker id`() {
        val history = (0 until 12).flatMap { i ->
            listOf(
                RealtimeDialogTurn("user", "u$i"),
                RealtimeDialogTurn("assistant", "a$i"),
            )
        }
        val raw = DoubaoRealtimeProtocol.buildSessionCreateJson(
            speakerId = "S_my_normal_voice",
            instructions = "你是阿烈，温柔简短聊天。",
            history = history,
            eventId = "evt-1",
        )
        val root = Json.parseToJsonElement(raw).jsonObject
        assertEquals("evt-1", root["event_id"]?.jsonPrimitive?.content)
        assertEquals("session.create", root["type"]?.jsonPrimitive?.content)
        val session = root["session"]!!.jsonObject
        assertEquals("1.2.6.1", session["model"]?.jsonPrimitive?.content)
        assertEquals("你是阿烈，温柔简短聊天。", session["instructions"]?.jsonPrimitive?.content)
        val audio = session["audio"]!!.jsonObject
        val inputFmt = audio["input"]!!.jsonObject["format"]!!.jsonObject
        assertEquals("pcm", inputFmt["type"]?.jsonPrimitive?.content)
        assertEquals(16000, inputFmt["rate"]?.jsonPrimitive?.int)
        val output = audio["output"]!!.jsonObject
        val outputFmt = output["format"]!!.jsonObject
        assertEquals("pcm_s16le", outputFmt["type"]?.jsonPrimitive?.content)
        assertEquals(24000, outputFmt["rate"]?.jsonPrimitive?.int)
        assertEquals("S_my_normal_voice", output["voice"]?.jsonPrimitive?.content)

        val context = root["extension"]!!.jsonObject["dialog"]!!.jsonObject["dialog_context"]!!.jsonArray
        assertEquals(20, context.size)
        assertEquals("user", context[0].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("u2", context[0].jsonObject["text"]?.jsonPrimitive?.content)
        assertEquals("assistant", context[19].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("a11", context[19].jsonObject["text"]?.jsonPrimitive?.content)
    }

    @Test
    fun `session create omits extension when history is empty and rejects unpaired history`() {
        val raw = DoubaoRealtimeProtocol.buildSessionCreateJson(
            speakerId = "S_voice",
            instructions = "你好",
            history = emptyList(),
        )
        val root = Json.parseToJsonElement(raw).jsonObject
        assertNull(root["extension"])

        assertAppError(R.string.voicechat_err_history) {
            DoubaoRealtimeProtocol.buildSessionCreateJson(
                speakerId = "S_voice",
                instructions = "你好",
                history = listOf(RealtimeDialogTurn("user", "only one")),
            )
        }
        assertAppError(R.string.voicechat_err_history) {
            DoubaoRealtimeProtocol.buildSessionCreateJson(
                speakerId = "S_voice",
                instructions = "你好",
                history = listOf(
                    RealtimeDialogTurn("assistant", "wrong first"),
                    RealtimeDialogTurn("user", "second"),
                ),
            )
        }
    }

    @Test
    fun `credentials validation rejects blank or newline secrets without leaking them`() {
        val secret = "sk-super-secret-value\n"
        try {
            DoubaoRealtimeProtocol.validateCredentials(secret, "S_voice")
            fail("Expected validation failure")
        } catch (expected: AppTextException) {
            assertEquals(AppText.of(R.string.voicechat_need_config), expected.text)
            assertFalse(expected.message.orEmpty().contains("sk-super-secret"))
        }
        assertAppError(R.string.voicechat_need_config) {
            DoubaoRealtimeProtocol.validateCredentials("valid-key", "   ")
        }
        assertAppError(R.string.media_err_key_format) {
            DoubaoRealtimeProtocol.validateCredentials("含中文的密钥", "S_voice")
        }
    }

    @Test
    fun `audio append and controls use exact seeduplex event shapes`() {
        val pcm = ByteArray(640) { (it % 256).toByte() }
        val audioJson = Json.parseToJsonElement(
            DoubaoRealtimeProtocol.buildAudioAppendJson(pcm, eventId = "evt-a"),
        ).jsonObject
        assertEquals("input_audio_buffer.append", audioJson["type"]?.jsonPrimitive?.content)
        assertEquals("evt-a", audioJson["event_id"]?.jsonPrimitive?.content)
        assertArrayEquals(pcm, Base64.getDecoder().decode(audioJson["audio"]!!.jsonPrimitive.content))

        for (badSize in listOf(0, 639, 641)) {
            assertAppError(R.string.voicechat_err_packet) {
                DoubaoRealtimeProtocol.buildAudioAppendJson(ByteArray(badSize))
            }
        }

        val expectedTypes = mapOf(
            RealtimeControl.PAUSE to "input_audio_mute.commit",
            RealtimeControl.RESUME to "input_audio_unmute.commit",
            RealtimeControl.COMMIT to "input_audio_buffer.commit",
            RealtimeControl.INTERRUPT to "response.cancel",
            RealtimeControl.END to "session.close",
        )
        for ((control, expectedType) in expectedTypes) {
            val event = Json.parseToJsonElement(
                DoubaoRealtimeProtocol.buildControlJson(control, eventId = "evt-c"),
            ).jsonObject
            assertEquals(setOf("type", "event_id"), event.keys)
            assertEquals(expectedType, event["type"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `extractDialogContext keeps last 10 complete pairs and strips stickers`() {
        val messages = buildList {
            for (i in 1..12) {
                add(UiMessage("u$i", MessageRole.USER, "问题 $i [[sticker:alie_happy]]"))
                add(UiMessage("a$i", MessageRole.ASSISTANT, "回答 $i [[sticker:alie_hug]]", status = MessageStatus.DONE))
            }
            add(UiMessage("u_err", MessageRole.USER, "失败的问题"))
            add(UiMessage("a_err", MessageRole.ASSISTANT, "出错了", status = MessageStatus.ERROR))
            add(UiMessage("u_tail", MessageRole.USER, "还没回的话"))
        }
        val context = DoubaoRealtimeProtocol.extractDialogContext(messages)
        assertEquals(20, context.size)
        assertEquals(RealtimeDialogTurn("user", "问题 3"), context.first())
        assertEquals(RealtimeDialogTurn("assistant", "回答 12"), context.last())
    }

    @Test
    fun `reducer handles real seeduplex event shapes including text field and anonymous audio delta`() {
        val reducer = DoubaoRealtimeReducer()
        assertEquals(listOf(RealtimeAction.SessionReady), reducer.onServerMessage("""{"type":"session.created"}"""))
        assertTrue(reducer.isReady)

        val started = reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.started","item_id":"q1"}""")
        assertTrue(started.any { it is RealtimeAction.ClearAudio })
        assertTrue(started.any { it == RealtimeAction.UserSpeakingChanged(true) })

        val partialUser = reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.delta","delta":"晚上好"}""")
        assertEquals(listOf(RealtimeAction.UserPartial("晚上好")), partialUser)

        val completedUser = reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q1","text":"晚上好呀"}""")
        assertTrue(completedUser.contains(RealtimeAction.UserTurnDone("q1", "晚上好呀")))

        val textDelta = reducer.onServerMessage("""{"type":"response.output_text.delta","question_id":"q1","response_id":"r1","delta":"晚上"}""")
        assertEquals(listOf(RealtimeAction.AssistantPartial("r1", "晚上")), textDelta)
        val textDelta2 = reducer.onServerMessage("""{"type":"response.output_text.delta","question_id":"q1","response_id":"r1","delta":"好！"}""")
        assertEquals(listOf(RealtimeAction.AssistantPartial("r1", "晚上好！")), textDelta2)
        val textDone = reducer.onServerMessage("""{"type":"response.output_text.done","question_id":"q1","response_id":"r1","text":"晚上好！"}""")
        assertEquals(
            listOf(RealtimeAction.AssistantTurnDone("r1", "q1", "晚上好！", interrupted = false)),
            textDone,
        )

        val audioStart = reducer.onServerMessage("""{"type":"response.output_audio.started","question_id":"q1","response_id":"r1"}""")
        assertEquals(listOf(RealtimeAction.AssistantSpeakingChanged(true)), audioStart)

        val pcm = byteArrayOf(1, 0, 2, 0)
        val encoded = Base64.getEncoder().encodeToString(pcm)
        val audioDelta = reducer.onServerMessage("""{"type":"response.output_audio.delta","delta":"$encoded"}""")
        val play = audioDelta.single() as RealtimeAction.PlayAudio
        assertArrayEquals(pcm, play.pcm24k)
        assertEquals(reducer.audioEpoch, play.epoch)

        val audioDone = reducer.onServerMessage("""{"type":"response.output_audio.done","response_id":"r1"}""")
        assertEquals(listOf(RealtimeAction.AssistantSpeakingChanged(false)), audioDone)
    }

    @Test
    fun `interrupt saves partial assistant reply and rejects late anonymous audio start`() {
        val reducer = DoubaoRealtimeReducer()
        reducer.onServerMessage("""{"type":"session.created"}""")
        reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q1","transcript":"讲个故事"}""")
        reducer.onServerMessage("""{"type":"response.output_text.delta","question_id":"q1","response_id":"r1","delta":"从前有座山"}""")
        reducer.onServerMessage("""{"type":"response.output_audio.started","question_id":"q1","response_id":"r1"}""")

        val interrupted = reducer.onLocalInterrupt()
        assertTrue(interrupted.contains(RealtimeAction.AssistantTurnDone("r1", "q1", "从前有座山", interrupted = true)))
        assertTrue(interrupted.any { it is RealtimeAction.ClearAudio })

        // 打断后晚到的匿名 audio.started（无 response_id / question_id）必须被拦截
        val lateStart = reducer.onServerMessage("""{"type":"response.output_audio.started"}""")
        assertTrue(lateStart.isEmpty())
        val lateAudio = reducer.onServerMessage("""{"type":"response.output_audio.delta","delta":"AQA="}""")
        assertTrue(lateAudio.isEmpty())
        val lateText = reducer.onServerMessage("""{"type":"response.output_text.done","question_id":"q1","response_id":"r1","text":"完整故事"}""")
        assertTrue(lateText.isEmpty())
    }

    @Test
    fun `late previous audio done does not disable current turn audio`() {
        val reducer = DoubaoRealtimeReducer()
        reducer.onServerMessage("""{"type":"session.created"}""")
        reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q1","text":"一"}""")
        reducer.onServerMessage("""{"type":"response.output_audio.started","question_id":"q1","response_id":"r1"}""")
        reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q2","text":"二"}""")
        reducer.onServerMessage("""{"type":"response.output_audio.started","question_id":"q2","response_id":"r2"}""")

        // 旧轮次的 audio.done 晚到，不得关闭当前 r2 的播放权限
        val staleDone = reducer.onServerMessage("""{"type":"response.output_audio.done","question_id":"q1","response_id":"r1"}""")
        assertTrue(staleDone.isEmpty())
        val activeAudio = reducer.onServerMessage("""{"type":"response.output_audio.delta","delta":"AgA="}""")
        assertEquals(1, activeAudio.size)
        assertTrue(activeAudio.single() is RealtimeAction.PlayAudio)
    }

    @Test
    fun `late interrupted start cannot steal audio or stop the new turn`() {
        val reducer = DoubaoRealtimeReducer()
        fun audio(kind: String, response: String? = null, question: String? = null) =
            reducer.onServerMessage(buildJsonObject {
                put("type", "response.output_audio.$kind")
                if (response != null) put("response_id", response)
                if (question != null) put("question_id", question)
                if (kind == "delta") put("delta", "AgA=")
            }.toString())
        reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q1","text":"一"}""")
        audio("started", "r1", "q1")
        reducer.onLocalInterrupt()
        reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q2","text":"二"}""")
        audio("started", "r2", "q2")
        assertTrue(audio("delta").single() is RealtimeAction.PlayAudio)

        assertTrue(audio("started", "r1", "q1").isEmpty())
        assertTrue(audio("delta", response = "r1").isEmpty())
        assertTrue(audio("delta", question = "q1").isEmpty())
        assertTrue(audio("delta").isEmpty())
        assertTrue(audio("done").isEmpty())
        assertTrue(audio("delta", response = "r2").single() is RealtimeAction.PlayAudio)
        assertTrue(audio("done", question = "q1").isEmpty())
        assertTrue(audio("delta").single() is RealtimeAction.PlayAudio)
        assertTrue(audio("delta", "r1", "q1").isEmpty())
        assertEquals(listOf(RealtimeAction.AssistantSpeakingChanged(false)), audio("done", "r2", "q2"))
        assertTrue(audio("delta").isEmpty())
    }

    @Test
    fun `invalid messages and server errors do not leak payloads and session closed marks clean close`() {
        val reducer = DoubaoRealtimeReducer()
        for (bad in listOf("", "{", "[]", "{}", """{"type":2}""")) {
            val actions = reducer.onServerMessage(bad)
            assertEquals(listOf(RealtimeAction.ProtocolError(R.string.voicechat_err_protocol)), actions)
        }
        val err = reducer.onServerMessage("""{"type":"error","message":"secret-key-leak"}""")
        assertEquals(listOf(RealtimeAction.ProtocolError(R.string.voicechat_err_server)), err)

        val closed = reducer.onServerMessage("""{"type":"session.closed"}""")
        assertTrue(closed.contains(RealtimeAction.SessionClosed))
        assertTrue(reducer.isClosedCleanly)
    }

    @Test
    fun `voice memory context omits citation markers and tool instructions`() {
        val context = MemorySelection.voiceContext(
            listOf(
                MemoryEntry(id = "mem-1", topic = "称呼", content = "用户喜欢被称为小星", updatedAt = 200L),
                MemoryEntry(id = "mem-2", topic = "", content = "平时晚上学习英语", updatedAt = 100L),
            ),
        )
        assertTrue(context.contains("[称呼] 用户喜欢被称为小星"))
        assertTrue(context.contains("- 平时晚上学习英语"))
        assertFalse(context.contains("【记忆："))
        assertFalse(context.contains("read_memories"))
    }

    @Test
    fun `microphone mute preserves assistant playback and does not pause the session`() {
        val reducer = DoubaoRealtimeReducer()
        reducer.onServerMessage("""{"type":"session.created"}""")
        reducer.onLocalMute()
        assertTrue(reducer.isMicMuted)
        assertFalse(reducer.isPaused)
        reducer.onServerMessage("""{"type":"response.output_audio.started","response_id":"r1"}""")
        val audio = reducer.onServerMessage("""{"type":"response.output_audio.delta","response_id":"r1","delta":"AQA="}""")
        assertTrue(audio.single() is RealtimeAction.PlayAudio)
        reducer.onLocalResume()
        assertFalse(reducer.isMicMuted)
    }

    @Test
    fun `pause clears audio and blocks playback until resumed, and usage accumulates`() {
        val reducer = DoubaoRealtimeReducer()
        reducer.onServerMessage("""{"type":"session.created"}""")
        reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q1","text":"hi"}""")
        reducer.onServerMessage("""{"type":"response.output_audio.started","question_id":"q1","response_id":"r1"}""")

        val paused = reducer.onLocalPause()
        assertTrue(reducer.isPaused)
        assertTrue(paused.any { it is RealtimeAction.ClearAudio })
        assertTrue(reducer.onServerMessage("""{"type":"response.output_audio.delta","delta":"AQA="}""").isEmpty())

        reducer.onLocalResume()
        assertFalse(reducer.isPaused)
        reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q2","text":"again"}""")
        reducer.onServerMessage("""{"type":"response.output_audio.started","question_id":"q2","response_id":"r2"}""")
        assertEquals(1, reducer.onServerMessage("""{"type":"response.output_audio.delta","delta":"AgA="}""").size)

        val u1 = reducer.onServerMessage("""{"type":"response.done","response":{"usage":{"input_tokens":12,"output_tokens":18,"total_tokens":30}}}""")
        assertEquals(listOf(RealtimeAction.UsageUpdated(RealtimeUsage(12, 18, 30))), u1)
        val u2 = reducer.onServerMessage("""{"type":"response.done","response":{"usage":{"input_tokens":3,"output_tokens":7,"total_tokens":10}}}""")
        assertEquals(listOf(RealtimeAction.UsageUpdated(RealtimeUsage(15, 25, 40))), u2)
    }

    @Test
    fun `call duration formatting is mm colon ss`() {
        assertEquals("00:00", formatCallDuration(-1))
        assertEquals("00:05", formatCallDuration(5))
        assertEquals("01:09", formatCallDuration(69))
        assertEquals("12:34", formatCallDuration(754))
    }

    private fun assertAppError(expectedRes: Int, block: () -> Unit) {
        try {
            block()
            fail("Expected AppTextException($expectedRes)")
        } catch (expected: AppTextException) {
            assertEquals(AppText.of(expectedRes), expected.text)
        }
    }
}
