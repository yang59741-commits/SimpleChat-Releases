package com.simplechat.app.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubaoRealtimeVisionBridgeTest {

    @Test
    fun buildUserTextItemJson_encodesRealtimeMessageEnvelope() {
        val prompt = DoubaoRealtimeProtocol.formatVoiceVisionPrompt("桌上有一杯拿铁和一本打开的笔记本")
        val raw = DoubaoRealtimeProtocol.buildUserTextItemJson(prompt, itemId = "photo1", eventId = "evt-vis-1")
        val root = Json.parseToJsonElement(raw).jsonObject
        assertEquals("evt-vis-1", root["event_id"]?.jsonPrimitive?.content)
        assertEquals("conversation.item.create", root["type"]?.jsonPrimitive?.content)
        val item = root["item"]!!.jsonObject
        assertEquals("photo1", item["id"]?.jsonPrimitive?.content)
        assertEquals("message", item["type"]?.jsonPrimitive?.content)
        assertEquals("user", item["role"]?.jsonPrimitive?.content)
        val firstPart = item["content"]!!.jsonArray.first().jsonObject
        assertEquals("input_text", firstPart["type"]?.jsonPrimitive?.content)
        assertTrue(firstPart["text"]!!.jsonPrimitive.content.contains("拿铁"))
    }

    @Test
    fun photoReplyUsesThePhotoParentAndRejectsLateSpeechAudio() {
        val reducer = DoubaoRealtimeReducer()
        reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"speech","text":"old"}""")
        reducer.onServerMessage("""{"type":"response.output_text.delta","question_id":"speech","response_id":"r1","delta":"old reply"}""")
        reducer.onLocalImage("photo1", "description")
        assertTrue(reducer.onServerMessage("""{"type":"response.output_audio.started","question_id":"speech","response_id":"r1"}""").isEmpty())
        val done = reducer.onServerMessage("""{"type":"response.output_text.done","response_id":"r2","text":"photo reply"}""")
        assertEquals(listOf(RealtimeAction.AssistantTurnDone("r2", "photo1", "photo reply", false)), done)
        assertTrue(reducer.onServerMessage("""{"type":"response.output_audio.started","response_id":"r2"}""")
            .contains(RealtimeAction.AssistantSpeakingChanged(true)))
    }

    @Test
    fun providerAssignedPhotoIdResolvesToThePersistedTurnForTextAndAudio() {
        val reducer = DoubaoRealtimeReducer()
        reducer.onLocalImage("photo1", "picture")
        reducer.onServerMessage("""{"type":"conversation.item.created","item":{"id":"server1","role":"user","content":[{"type":"input_text","text":"picture"}]}}""")
        val audio = reducer.onServerMessage("""{"type":"response.output_audio.started","response_id":"r","question_id":"server1"}""")
        assertTrue(audio.contains(RealtimeAction.AssistantSpeakingChanged(true)))
        val delta = reducer.onServerMessage("""{"type":"response.output_audio.delta","response_id":"r","question_id":"server1","delta":"AAA="}""")
        assertTrue(delta.single() is RealtimeAction.PlayAudio)
        val done = reducer.onServerMessage("""{"type":"response.output_text.done","response_id":"r","question_id":"server1","text":"ok"}""")
        assertEquals(listOf(RealtimeAction.AssistantTurnDone("r", "photo1", "ok", false)), done)
    }

    @Test
    fun firstPhotoAudioCanIdentifyAnUnacknowledgedServerItem() {
        val reducer = DoubaoRealtimeReducer()
        reducer.onServerMessage("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"old","text":"earlier question"}""")
        reducer.onLocalImage("photo1", "picture")
        assertTrue(reducer.onServerMessage("""{"type":"response.output_audio.started","question_id":"old","response_id":"late"}""").isEmpty())
        assertTrue(reducer.onServerMessage("""{"type":"response.output_audio.started","question_id":"new-server-id","response_id":"r2"}""")
            .contains(RealtimeAction.AssistantSpeakingChanged(true)))
        val done = reducer.onServerMessage("""{"type":"response.output_text.done","question_id":"new-server-id","response_id":"r2","text":"photo"}""")
        assertEquals(listOf(RealtimeAction.AssistantTurnDone("r2", "photo1", "photo", false)), done)
    }

    @Test
    fun buildResponseCreateJson_encodesTriggerEvent() {
        val raw = DoubaoRealtimeProtocol.buildResponseCreateJson(eventId = "evt-resp-1")
        val root = Json.parseToJsonElement(raw).jsonObject
        assertEquals("evt-resp-1", root["event_id"]?.jsonPrimitive?.content)
        assertEquals("response.create", root["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun appendVisualContext_respectsMaxInstructionsBudget() {
        val longBase = "A".repeat(DoubaoRealtimeProtocol.MAX_INSTRUCTIONS_CHARS)
        val combined = DoubaoRealtimeProtocol.appendVisualContext(longBase, "窗外正在下小雨，路灯亮了")
        assertTrue(combined.length <= DoubaoRealtimeProtocol.MAX_INSTRUCTIONS_CHARS)
        assertTrue(combined.contains("窗外正在下小雨"))
    }
}
