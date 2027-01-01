package com.simplechat.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.RemoteModelInfo
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class QuickSetupProfileTest {
    @Test fun quickSetupFillsOnlyAnEmptyDefaultAndKeepsConfiguredProfiles() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "quick-setup-${UUID.randomUUID()}"
        val file = File(app.cacheDir, "$name.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(prefName: String, mode: Int) = app.getSharedPreferences(name, mode)
        }
        try {
            val store = SettingsStore(context, PreferenceDataStoreFactory.create(scope = scope) { file })
            store.createQuickProfile(ProviderKind.CUSTOM, "https://one.example/v1/", " first ", " one ")
            val first = store.flow.first()
            assertEquals(1, first.providerProfiles.size)
            assertEquals("https://one.example/v1", first.baseUrl)
            assertEquals("first", first.apiKey)
            assertEquals("one", first.modelId)
            assertTrue(runCatching {
                store.createQuickProfile(ProviderKind.CUSTOM, "https://two.example", "bad key", "two")
            }.isFailure)
            assertEquals(first, store.flow.first())

            store.createQuickProfile(
                ProviderKind.CUSTOM, "https://two.example", "second", "two",
                listOf(RemoteModelInfo("two", contextWindow = 8192)),
            )
            val second = store.flow.first()
            assertEquals(2, second.providerProfiles.size)
            assertEquals(first.activeProfile, second.providerProfiles.first())
            assertEquals("second", second.apiKey)
            assertEquals(8192, second.activeProfile?.fetchedContextWindows?.get("two"))
            assertNull(second.auxiliaryConnection())
            store.setAuxiliaryModel(first.activeProfileId, "one")
            val selected = store.flow.first()
            assertEquals(second.activeProfileId, selected.activeProfileId)
            assertEquals("two", selected.modelId)
            assertEquals("first", selected.auxiliaryConnection()?.apiKey)
            store.setAuxiliaryModel("", "")
            assertEquals(second, store.flow.first())

            val local = "http://127.0.0.1:8765/v1"
            assertTrue(runCatching {
                store.createQuickProfile(ProviderKind.CUSTOM, "https://one.example/v1", "", "remote")
            }.isFailure)
            store.createQuickProfile(ProviderKind.CUSTOM, local, "", "local")
            val anonymous = store.flow.first()
            assertEquals(3, anonymous.providerProfiles.size)
            assertEquals(local, anonymous.baseUrl)
            assertTrue(anonymous.apiKey.isEmpty() && anonymous.canUseChat)
            store.selectProfile(second.activeProfileId)
            store.setBaseUrl(local)
            assertTrue(store.flow.first().activeProfile!!.effectiveKeys.isEmpty())
            store.setApiKey("local-key")
            store.setBaseUrl("http://127.0.0.1:8765/v2")
            assertEquals("local-key", store.flow.first().apiKey)
            store.setBaseUrl("http://127.0.0.1:8766/v1")
            assertTrue(store.flow.first().activeProfile!!.effectiveKeys.isEmpty())
        } finally {
            scope.cancel()
            app.deleteSharedPreferences(name)
            file.delete()
        }
    }
}
