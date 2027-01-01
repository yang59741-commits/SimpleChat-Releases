package com.simplechat.app.ui.settings

import com.simplechat.app.R
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.RemoteModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickSetupDraftTest {
    @Test fun localGatewaysAcceptEmptyKeysAndRespectLanConsent() {
        val draft = QuickSetupDraft(ProviderKind.CUSTOM)
        draft.changeEndpoint("https://one.example/v1")
        assertFalse(draft.keyOptional)
        draft.changeKey("remote")
        draft.changeEndpoint("http://127.0.0.1:8765/v1")
        assertTrue(draft.keyOptional)
        assertTrue(draft.key.isBlank())
        draft.changeKey("local")
        draft.changeKey("")
        assertTrue(draft.key.isBlank())

        val lan = "http://192.168.1.12:8765/v1"
        assertTrue(runCatching { draft.changeEndpoint(lan) }.isFailure)
        assertEquals("http://127.0.0.1:8765/v1", draft.url)
        draft.changeEndpoint(lan, allowLanHttp = true)
        assertTrue(draft.keyOptional)
        assertEquals(R.string.chat_gateway_lan_disabled, gatewayUrlError(draft.url, allowLanHttp = false))
        assertEquals(R.string.chat_gateway_url_invalid, gatewayUrlError("http://one.example", allowLanHttp = true))
    }

    @Test fun changingEndpointNeverTransfersCredentialsOrResults() {
        val draft = QuickSetupDraft(ProviderKind.CUSTOM)
        draft.changeEndpoint("https://one.example/v1")
        draft.changeKey("first")
        draft.showModels(listOf(RemoteModelInfo("one")))
        draft.changeEndpoint("https://one.example/v1/")
        assertEquals("first", draft.key)
        assertEquals("one", draft.model)

        assertTrue(runCatching { draft.changeEndpoint("http://unsafe.example") }.isFailure)
        assertEquals("https://one.example/v1", draft.url)
        draft.changeEndpoint("https://two.example")
        assertTrue(draft.key.isEmpty())
        assertTrue(draft.models.isEmpty())
        assertTrue(draft.model.isEmpty())
        assertFalse(draft.tested)
    }

    @Test fun chooseOnlyUnambiguousModelsAndKeepManualEntries() {
        val draft = QuickSetupDraft(ProviderKind.CUSTOM)
        draft.changeEndpoint("https://one.example")
        draft.changeKey("value")
        draft.showModels(listOf(RemoteModelInfo("a"), RemoteModelInfo("b")))
        assertTrue(draft.model.isBlank())
        draft.model = "manual"
        draft.changeKey("different")
        assertFalse(draft.tested)
        assertTrue(draft.models.isEmpty())
        draft.showModels(listOf(RemoteModelInfo("a")))
        assertEquals("manual", draft.model)
    }

    @Test fun unavailableDefaultRequiresExplicitChoiceIfMultipleModelsAreOffered() {
        val draft = QuickSetupDraft(ProviderKind.DEEPSEEK)
        val models = listOf(RemoteModelInfo("a"), RemoteModelInfo("b"))
        draft.showModels(models + RemoteModelInfo("a"))
        assertEquals(models, draft.models)
        assertTrue(draft.model.isBlank())
    }
}
