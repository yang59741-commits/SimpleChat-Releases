package com.simplechat.app.settings.catalog

import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ConversationModelLock
import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsProposalRoutingTest {
    @Test fun switchingConnectionAndStrategyCanBeUndoneTogether() = withProfiles {
        settings.setProfileKeyStrategy(a, GatewayKeyStrategy.ROUND_ROBIN)
        val snapshot = applyAll(
            SettingChangeRequest(Keys.API_ACTIVE_PROFILE, b),
            SettingChangeRequest(Keys.API_KEY_STRATEGY, GatewayKeyStrategy.ROUND_ROBIN.name),
        )
        assertEquals(b, settings.flow.first().activeProfileId)
        assertEquals(GatewayKeyStrategy.ROUND_ROBIN, profile(b).keyStrategy)

        assertTrue(engine.undo(snapshot))
        assertEquals(a, settings.flow.first().activeProfileId)
        assertEquals(GatewayKeyStrategy.ROUND_ROBIN, profile(a).keyStrategy)
        assertEquals(GatewayKeyStrategy.PRIORITY_FAILOVER, profile(b).keyStrategy)
    }

    @Test fun undoUsesTheOriginalConnectionAndModelAfterAManualSwitch() = withProfiles {
        val sharedModel = "routing-shared"
        settings.selectProfile(b, sharedModel)
        settings.setModelContextWindow(b, sharedModel, 96000)
        settings.selectProfile(a, sharedModel)
        assertNull(profile(a).offThinkingAsLow)
        val snapshot = applyAll(
            SettingChangeRequest(Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE, "64000"),
            SettingChangeRequest(Keys.API_OFF_THINKING_AS_LOW, "true"),
        )
        assertEquals(64000, profile(a).contextWindowOverrides[sharedModel])
        assertEquals(true, profile(a).offThinkingAsLow)
        settings.selectProfile(b)

        assertTrue(engine.undo(snapshot))
        assertEquals(b, settings.flow.first().activeProfileId)
        assertNull(profile(a).contextWindowOverrides[sharedModel])
        assertNull(profile(a).offThinkingAsLow)
        assertEquals(96000, profile(b).contextWindowOverrides[sharedModel])
        assertNull(profile(b).offThinkingAsLow)
    }

    @Test fun undoingAGlobalModelSwitchRestoresBothProfiles() = withProfiles {
        settings.selectProfile(b, "routing-b-original")
        settings.selectProfile(a, "routing-a-original")
        val snapshot = applyAll(SettingChangeRequest(Keys.API_MODEL, "$b::routing-b-new"))
        assertEquals(b, settings.flow.first().activeProfileId)
        assertEquals("routing-b-new", profile(b).modelId)

        assertTrue(engine.undo(snapshot))
        assertEquals(a, settings.flow.first().activeProfileId)
        assertEquals("routing-a-original", profile(a).modelId)
        assertEquals("routing-b-original", profile(b).modelId)
    }

    @Test fun selectingOnlyTheLockAndOverrideUsesTheProposedModelWithoutSwitchingProfiles() = withProfiles {
        val conversation = UUID.randomUUID().toString()
        val proposedModel = "routing-b-proposed"
        val previousLock = ConversationModelLock(a, "routing-a-pinned")
        try {
            settings.selectProfile(b, "routing-b-original")
            settings.setModelContextWindow(b, proposedModel, 96000)
            settings.selectProfile(a, "routing-a-original")
            val proposal = engine.buildProposal(
                listOf(
                    SettingChangeRequest(Keys.API_MODEL, "$b::$proposedModel"),
                    SettingChangeRequest(Keys.API_CONVERSATION_MODEL_LOCK, "true"),
                    SettingChangeRequest(Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE, "64000"),
                ),
                "routing", SettingsAssistantContext(activeConversationId = conversation),
            )
            assertEquals(proposal.rejected.toString(), 3, proposal.items.size)
            val lockItem = proposal.items.single { it.key == Keys.API_CONVERSATION_MODEL_LOCK }
            assertTrue(proposedModel in (lockItem.title + lockItem.newValueDisplay))
            val overrideItem = proposal.items.single { it.key == Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE }

            // 确认前另行设置的会话锁才是撤销应恢复的原值。
            labels.setConversationModelLock(conversation, previousLock.profileId, previousLock.modelId)
            val result = engine.applyProposal(proposal, setOf(lockItem.id, overrideItem.id))
            assertEquals(result.skippedReasons.toString(), 2, result.appliedCount)
            assertEquals(a, settings.flow.first().activeProfileId)
            assertEquals("routing-b-original", profile(b).modelId)
            assertEquals(ConversationModelLock(b, proposedModel), labels.modelLockFor(conversation))
            assertEquals(64000, profile(b).contextWindowOverrides[proposedModel])
            assertTrue(profile(a).contextWindowOverrides.isEmpty())

            assertTrue(engine.undo(checkNotNull(result.undoSnapshot)))
            assertEquals(a, settings.flow.first().activeProfileId)
            assertEquals(previousLock, labels.modelLockFor(conversation))
            assertEquals(96000, profile(b).contextWindowOverrides[proposedModel])
        } finally {
            labels.clearConversationModelLock(conversation)
        }
    }

    @Test fun switchingToAnotherProfilesModelAppliesTheProtocolToThatProfile() = withProfiles {
        settings.setApiStyle("OPENAI", a)
        settings.setApiStyle("OPENAI", b)
        settings.selectProfile(b, "routing-b-original")
        settings.selectProfile(a, "routing-a-original")
        val snapshot = applyAll(
            SettingChangeRequest(Keys.API_STYLE, "ANTHROPIC"),
            SettingChangeRequest(Keys.API_MODEL, "$b::routing-b-proposed"),
        )
        assertEquals(b, settings.flow.first().activeProfileId)
        assertEquals("routing-b-proposed", profile(b).modelId)
        assertEquals("ANTHROPIC", profile(b).apiStyleId)
        assertEquals("OPENAI", profile(a).apiStyleId)

        assertTrue(engine.undo(snapshot))
        assertEquals(a, settings.flow.first().activeProfileId)
        assertEquals("routing-a-original", profile(a).modelId)
        assertEquals("routing-b-original", profile(b).modelId)
        assertEquals("OPENAI", profile(a).apiStyleId)
        assertEquals("OPENAI", profile(b).apiStyleId)
    }

    @Test fun explicitlyNamedConnectionKeepsAnUnlistedModel() = withProfiles {
        val model = "routing-" + UUID.randomUUID()
        settings.setProfileModels(b, listOf(model))
        val originalB = profile(b).modelId
        val proposal = engine.buildProposal(listOf(SettingChangeRequest(Keys.API_MODEL, "$a::$model")), "model")

        assertEquals("$a::$model", proposal.items.single().newValueRaw)
        val result = engine.applyProposal(proposal, setOf(proposal.items.single().id))
        assertEquals(1, result.appliedCount)
        assertEquals(a, settings.flow.first().activeProfileId)
        assertEquals(model, profile(a).modelId)
        assertEquals(originalB, profile(b).modelId)
        assertTrue(engine.undo(checkNotNull(result.undoSnapshot)))
    }

    @Test fun aConversationTemperatureRequestCannotChangeGlobalTemperature() = withProfiles {
        val original = settings.flow.first().temperature
        val value = if (original == 0.5f) "1.0" else "0.5"
        val request = SettingChangeRequest(Keys.CHAT_TEMPERATURE, value, SettingScope.CONVERSATION)
        val proposal = engine.buildProposal(
            listOf(request), "temperature", SettingsAssistantContext(activeConversationId = UUID.randomUUID().toString()),
        )
        assertTrue(proposal.items.isEmpty())
        assertEquals(Keys.CHAT_TEMPERATURE, proposal.rejected.single().key)
        assertEquals(0, engine.applyProposal(proposal, emptySet()).appliedCount)
        assertEquals(original, settings.flow.first().temperature, 0f)
    }

    private class Fixture(
        val settings: SettingsStore,
        val engine: SettingsCatalogEngine,
        val labels: BranchLabelStore,
        val a: String,
        val b: String,
    ) {
        suspend fun profile(id: String) = settings.flow.first().providerProfiles.single { it.id == id }

        suspend fun applyAll(vararg requests: SettingChangeRequest): SettingsUndoSnapshot {
            val proposal = engine.buildProposal(requests.toList(), "routing")
            assertEquals(proposal.rejected.toString(), requests.size, proposal.items.size)
            val result = engine.applyProposal(proposal, proposal.items.map { it.id }.toSet())
            assertEquals(result.skippedReasons.toString(), requests.size, result.appliedCount)
            return checkNotNull(result.undoSnapshot)
        }
    }

    private fun withProfiles(test: suspend Fixture.() -> Unit) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val settings = app.container.settingsStore
        val originalActive = settings.flow.first().activeProfileId
        val created = mutableListOf<String>()
        try {
            val a = settings.addProfile("Routing test A", ProviderKind.CUSTOM).also { created.add(it) }
            val b = settings.addProfile("Routing test B", ProviderKind.CUSTOM).also { created.add(it) }
            settings.selectProfile(a)
            Fixture(settings, app.container.settingsCatalogEngine, app.container.branchLabelStore, a, b).test()
        } finally {
            try {
                settings.selectProfile(originalActive)
            } finally {
                for (id in created) settings.removeProfile(id)
            }
        }
    }
}
