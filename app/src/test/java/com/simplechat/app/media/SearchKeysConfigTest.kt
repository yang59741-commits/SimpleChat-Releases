package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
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
}
