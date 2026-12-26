package com.simplechat.app.memory

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmersiveMemoryAdaptationTest {

    private val nov30 = LocalDate.of(2026, 11, 30).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun newStore(initial: MemoryState = MemoryState()): MemoryStore {
        var rawPrefs: String? = null
        val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getString" -> rawPrefs ?: args!![1]
                "edit" -> {
                    var pending: String? = null
                    Proxy.newProxyInstance(
                        SharedPreferences.Editor::class.java.classLoader,
                        arrayOf(SharedPreferences.Editor::class.java),
                    ) { editor, editMethod, editArgs ->
                        when (editMethod.name) {
                            "putString" -> {
                                pending = editArgs!![1] as String?
                                editor
                            }
                            "commit" -> {
                                rawPrefs = pending
                                true
                            }
                            else -> error("Unexpected editor op ${editMethod.name}")
                        }
                    } as SharedPreferences.Editor
                }
                "registerOnSharedPreferenceChangeListener", "unregisterOnSharedPreferenceChangeListener" -> null
                else -> error("Unexpected prefs op ${method.name}")
            }
        } as SharedPreferences
        return MemoryStore(
            prefs = prefs,
            encrypt = { plain -> "enc:$plain" },
            decrypt = { raw -> raw.removePrefix("enc:").takeIf { raw.startsWith("enc:") }.orEmpty() },
        ).also { store ->
            runBlocking { store.restore { initial to Unit } }
        }
    }

    @Test
    fun `MemorySelection immersive context preserves M1 aliases for tools while suppressing citation markers`() = runBlocking {
        val entries = listOf(
            MemoryEntry(id = "mem-tea", topic = "饮品", content = "喜欢喝乌龙茶", category = "preference", createdAt = 100L, updatedAt = nov30, sourceConversationId = "conv-9"),
            MemoryEntry(id = "mem-city", topic = "所在地", content = "住在杭州", category = "profile", createdAt = 200L, updatedAt = 1L),
        )
        var stdIdx = 0
        val standard = MemorySelection.contextWithSources(
            entries = entries,
            query = "茶",
            aliasOf = { "M${++stdIdx}" },
            zone = ZoneOffset.UTC,
            immersive = false,
        )
        assertTrue("【记忆：编号】" in standard.text)
        assertTrue("【记忆：M1】" in standard.text)
        assertEquals("M1", standard.aliases["mem-tea"])

        var immIdx = 0
        val immersive = MemorySelection.contextWithSources(
            entries = entries,
            query = "茶",
            aliasOf = { "M${++immIdx}" },
            zone = ZoneOffset.UTC,
            immersive = true,
        )
        assertEquals(standard.aliases, immersive.aliases)
        assertEquals("M1", immersive.aliases["mem-tea"])
        assertEquals("M2", immersive.aliases["mem-city"])
        assertTrue("共同经历" in immersive.text)
        assertTrue("切勿在回复正文中输出" in immersive.text)
        assertTrue("（编号：M1；偏好；更新：2026-11-30；来源会话：conv-9）" in immersive.text)
        assertTrue("（编号：M2；资料）" in immersive.text)
        assertFalse("【记忆：M1】" in immersive.text)
        assertFalse("【记忆：M2】" in immersive.text)
        assertFalse("【记忆：编号】" in immersive.text)
        assertFalse("引用标记本身已表明出处" in immersive.text)

        var turnIdx = 0
        val fromTurn = MemorySelection.contextForTurn(
            entries = entries,
            query = "茶",
            aliasOf = { "M${++turnIdx}" },
            semanticScores = emptyMap(),
            immersive = true,
        )
        assertEquals(immersive.aliases, fromTurn.aliases)
        assertTrue("共同经历" in fromTurn.text)
        assertFalse("【记忆：M1】" in fromTurn.text)
    }

    @Test
    fun `MemoryEngine immersive mode keeps writes enabled suppresses citation tags and adds gentle caution`() = runBlocking {
        val existing = MemoryEntry(id = "mem-1", topic = "饮品偏好", content = "喜欢喝热美式", category = "preference")
        val store = newStore(MemoryState(entries = listOf(existing), writeMode = MemoryWriteMode.AUTO))
        val engine = MemoryEngine(store)

        var aliasSeq = 0
        val ctx = engine.contextWithSources(
            query = "咖啡",
            aliasOf = { "M${++aliasSeq}" },
            conversationId = "conv-rp",
            immersive = true,
        )
        assertEquals("M1", ctx.aliases["mem-1"])
        assertTrue("编号：M1" in ctx.text)
        assertFalse("【记忆：M1】" in ctx.text)

        val tools = engine.toolsForTurn(
            conversationId = "conv-rp",
            userMessageId = "u1",
            userText = "记住我现实中改喝冰美式了，另外把饮品偏好忘掉吧",
            aliasOf = { if (it.id == "mem-1") "M1" else "M2" },
            roleplay = false,
            preseededSnapshot = ctx.snapshotEntries,
            aliasResolver = { token -> ctx.aliases.entries.firstOrNull { it.value.equals(token, ignoreCase = true) }?.key },
            immersive = true,
        )
        assertNotNull(tools)
        val toolNames = tools!!.definitions.map { it.function["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("read_memories", "save_memory", "delete_memory", "restore_memory"), toolNames)

        // Policy omits citation-tag requirement and includes gentle immersive caution.
        assertFalse("标注【记忆：编号】" in tools.cacheablePolicy)
        assertTrue("共同经历" in tools.cacheablePolicy)
        assertTrue("沉浸式角色扮演" in tools.cacheablePolicy)
        assertTrue("虚构剧情" in tools.cacheablePolicy)
        assertTrue("仍可正常写入与更新" in tools.cacheablePolicy)

        // read_memories instruction omits 【记忆：ref_id】 requirement.
        val readJson = Json.parseToJsonElement(tools.execute("read_memories", "{}")).jsonObject
        val instruction = readJson["instruction"]!!.jsonPrimitive.content
        assertFalse("【记忆：ref_id】" in instruction)
        assertFalse("【记忆：memory_id】" in instruction)
        assertTrue("共同经历" in instruction)
        assertTrue("沉浸式角色扮演" in instruction)

        // Writes and deletes are NOT blocked in immersive mode; M1 alias works cleanly.
        val saveResp = Json.parseToJsonElement(
            tools.execute(
                "save_memory",
                """{"memory_id":"M1","topic":"饮品偏好","category":"preference","content":"现实中改喝冰美式","evidence":"记住我现实中改喝冰美式了"}""",
            ),
        ).jsonObject
        assertEquals("updated", saveResp["status"]!!.jsonPrimitive.content)
        assertEquals("现实中改喝冰美式", store.read().entries.single().content)

        val delResp = Json.parseToJsonElement(
            tools.execute(
                "delete_memory",
                """{"memory_id":"M1","evidence":"把饮品偏好忘掉吧"}""",
            ),
        ).jsonObject
        assertEquals("deleted", delResp["status"]!!.jsonPrimitive.content)
        assertTrue(store.read().entries.isEmpty())
    }

    @Test
    fun `MemoryToolSession standard mode remains unchanged while immersive covers HYBRID and READ_ONLY`() = runBlocking {
        val entry = MemoryEntry(id = "e1", topic = "习惯", content = "早起", category = "preference")
        val standardAuto = MemoryToolSession(
            conversationId = "c",
            messageId = "m",
            userText = "你好",
            read = { MemoryState(entries = listOf(entry), writeMode = MemoryWriteMode.AUTO) },
            save = { _, _ -> MemorySaveResult("existing") },
            reportError = {},
            writeMode = MemoryWriteMode.AUTO,
            immersive = false,
        )
        assertTrue("并标注【记忆：编号】" in standardAuto.cacheablePolicy)
        assertFalse("沉浸式角色扮演" in standardAuto.cacheablePolicy)
        val stdInstruction = Json.parseToJsonElement(standardAuto.execute("read_memories", "{}"))
            .jsonObject["instruction"]!!.jsonPrimitive.content
        assertTrue("按【记忆：ref_id】标注" in stdInstruction)

        val immersiveHybrid = MemoryToolSession(
            conversationId = "c",
            messageId = "m",
            userText = "你好",
            read = { MemoryState(entries = listOf(entry), writeMode = MemoryWriteMode.HYBRID) },
            save = { _, _ -> MemorySaveResult("existing") },
            reportError = {},
            writeMode = MemoryWriteMode.HYBRID,
            immersive = true,
        )
        assertTrue("混合确认模式" in immersiveHybrid.cacheablePolicy)
        assertTrue("沉浸式角色扮演" in immersiveHybrid.cacheablePolicy)
        assertFalse("并标注【记忆：编号】" in immersiveHybrid.cacheablePolicy)

        val immersiveReadOnly = MemoryToolSession(
            conversationId = "c",
            messageId = "m",
            userText = "你好",
            read = { MemoryState(entries = listOf(entry), writeMode = MemoryWriteMode.READ_ONLY) },
            save = { _, _ -> MemorySaveResult("existing") },
            reportError = {},
            writeMode = MemoryWriteMode.READ_ONLY,
            readOnly = true,
            immersive = true,
        )
        assertTrue("只读记忆模式" in immersiveReadOnly.cacheablePolicy)
        assertTrue("沉浸式角色扮演" in immersiveReadOnly.cacheablePolicy)
        assertFalse("标注【记忆：编号】" in immersiveReadOnly.cacheablePolicy)
    }

    @Test
    fun `PostTurnMemoryExtractor buildPrompt includes mode_note only when immersiveRoleplay is true`() {
        val standardPrompt = PostTurnMemoryExtractor.buildPrompt(
            userText = "我平时喜欢喝乌龙茶",
            assistantText = "好的，知道了。",
            existing = emptyList(),
            immersiveRoleplay = false,
        )
        val standardObj = Json.parseToJsonElement(standardPrompt).jsonObject
        assertNull(standardObj["mode_note"])

        val defaultPrompt = PostTurnMemoryExtractor.buildPrompt(
            userText = "我平时喜欢喝乌龙茶",
            assistantText = "好的，知道了。",
            existing = emptyList(),
        )
        assertEquals(standardPrompt, defaultPrompt)

        val immersivePrompt = PostTurnMemoryExtractor.buildPrompt(
            userText = "我平时喜欢喝乌龙茶",
            assistantText = "好的，知道了。",
            existing = emptyList(),
            immersiveRoleplay = true,
        )
        val immersiveObj = Json.parseToJsonElement(immersivePrompt).jsonObject
        val modeNote = immersiveObj["mode_note"]?.jsonPrimitive?.content
        assertNotNull(modeNote)
        assertTrue("沉浸式角色扮演" in modeNote!!)
        assertTrue("虚构剧情" in modeNote)
        assertTrue("仍可正常提取" in modeNote)
    }
}
