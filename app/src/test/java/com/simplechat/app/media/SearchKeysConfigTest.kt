package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.net.WebSearchProvider.BOCHA
import com.simplechat.app.net.WebSearchProvider.TAVILY
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SearchKeysConfigTest {
    @Test fun `legacy first key and extra slots round trip without losing blank positions`() {
        val old = Json.decodeFromString<MediaConfig>("""{"searchApiKey":"first"}""")
        assertEquals(listOf("first"), old.webSearchKeys())
        val config = old.withSearchKey(4, "fifth")
        assertEquals(listOf("", "", "", "fifth"), config.searchApiKeys)
        assertEquals(listOf("first", "fifth"), config.webSearchKeys())
        val restored = Json.decodeFromString<MediaConfig>(Json.encodeToString(MediaConfig.serializer(), config))
        assertEquals(config, restored)
    }

    @Test fun `key list is trimmed deduplicated and contains at most five credentials`() {
        assertEquals(listOf("first", "second", "third", "fifth"),
            MediaConfig(searchApiKey = " first ", searchApiKeys = listOf("second", "third", "first", "fifth")).webSearchKeys())
        assertTrue(MediaConfig().webSearchKeys().isEmpty())
    }

    @Test fun `overfull imports and unsafe keys fail explicitly`() {
        val overfull = Json.decodeFromString<MediaConfig>("""{"searchApiKeys":["a","b","c","d","e"]}""")
        try { overfull.webSearchKeys(); fail("Expected overfull list rejection") }
        catch (error: AppTextException) { assertEquals(R.string.web_err_too_many_keys, error.text.resId) }
        try { MediaConfig(searchApiKeys = listOf("key\nheader")).webSearchKeys(); fail("Expected invalid key rejection") }
        catch (error: AppTextException) { assertEquals(R.string.web_err_missing_key, error.text.resId) }
    }

    @Test fun `legacy Bocha credentials stay with Bocha across switches and serialization`() {
        val old = Json.decodeFromString<MediaConfig>(
            """{"searchProvider":"BOCHA","searchApiKeys":["","bocha-3","","bocha-5"]}""",
        )
        val switched = old.withSearchProvider(TAVILY)
        assertTrue(switched.webSearchKeys().isEmpty())
        assertEquals(listOf("", "", "bocha-3", "", "bocha-5"), switched.otherSearchApiKeys)
        assertEquals(old, switched.withSearchProvider(BOCHA))

        val both = switched.withSearchKey(0, " tavily ").withSearchKey(4, "tavily")
        val restored = Json.decodeFromString<MediaConfig>(Json.encodeToString(MediaConfig.serializer(), both))
        assertEquals(both, restored.withSearchProvider(TAVILY))
        val bocha = restored.withSearchProvider(BOCHA)
        assertEquals(listOf("bocha-3", "bocha-5"), bocha.webSearchKeys())
        assertEquals(listOf("tavily"), bocha.webSearchKeys(TAVILY))
        assertEquals(both, bocha.withSearchProvider(TAVILY))
    }

    @Test fun `partial import switches providers before inheriting unspecified slots`() {
        val tavily = MediaConfig(searchApiKey = "t1").withSearchKey(3, "t4")
        val bocha = MediaConfigStore.mergeImport("""{"searchProvider":"BOCHA","searchApiKeys":["b2"]}""", tavily)
        assertEquals(BOCHA, bocha.searchProvider)
        assertEquals("", bocha.searchApiKey)
        assertEquals(listOf("b2"), bocha.webSearchKeys())
        assertEquals(listOf("t1", "t4"), bocha.webSearchKeys(TAVILY))

        val updated = MediaConfigStore.mergeImport(
            """{"searchProvider":"TAVILY","searchApiKey":"new-t1","searchApiKeys":[],"otherSearchApiKeys":[""]}""",
            bocha,
        )
        assertEquals(listOf("new-t1", "t4"), updated.webSearchKeys())
        assertEquals(listOf("b2"), updated.webSearchKeys(BOCHA))
        val unchanged = MediaConfigStore.mergeImport("""{"searchProvider":"BOCHA"}""", updated)
        assertEquals(listOf("b2"), unchanged.webSearchKeys())
        assertEquals(listOf("new-t1", "t4"), unchanged.webSearchKeys(TAVILY))
    }

    @Test fun `imports without a provider update only specified fields for the current selection`() {
        val config = MediaConfig(searchProvider = BOCHA, searchApiKey = "b1", otherSearchApiKeys = listOf("t1"))
        val added = MediaConfigStore.mergeImport("""{"searchApiKeys":["b2"]}""", config)
        assertEquals(BOCHA, added.searchProvider)
        assertEquals(listOf("b1", "b2"), added.webSearchKeys())
        assertEquals(listOf("t1"), added.webSearchKeys(TAVILY))
        val changed = MediaConfigStore.mergeImport("""{"otherSearchApiKeys":["","t2","","","t5"]}""", added)
        assertEquals(listOf("t2", "t5"), changed.webSearchKeys(TAVILY))
        assertEquals(added.webSearchKeys(), changed.webSearchKeys())
    }

    @Test fun `both provider lists enforce slot limits and format before persistence`() {
        val invalid = MediaConfig(searchApiKey = "valid", otherSearchApiKeys = listOf("bad\nkey"))
        assertEquals(listOf("valid"), invalid.webSearchKeys())
        assertThrows(AppTextException::class.java) { invalid.validateSearchKeys() }
        for (input in listOf(
            """{"searchApiKeys":["","","","",""]}""",
            """{"otherSearchApiKeys":["1","2","3","4","5","6"]}""",
            """{"otherSearchApiKeys":["","","","","",""]}""",
        )) {
            val error = assertThrows(AppTextException::class.java) { MediaConfigStore.mergeImport(input, MediaConfig()) }
            assertEquals(R.string.web_err_too_many_keys, error.text.resId)
        }
        val error = assertThrows(AppTextException::class.java) {
            MediaConfigStore.mergeImport("""{"otherSearchApiKeys":["bad\nkey"]}""", MediaConfig())
        }
        assertEquals(R.string.web_err_missing_key, error.text.resId)
    }
}
