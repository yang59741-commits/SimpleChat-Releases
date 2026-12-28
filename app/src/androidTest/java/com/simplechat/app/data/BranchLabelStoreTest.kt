package com.simplechat.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class BranchLabelStoreTest {
    @Test fun concurrentUpdatesAreVisibleAfterReopening() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val name = "branch-labels-${UUID.randomUUID()}"
        val fixture = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(key: String, mode: Int) = app.getSharedPreferences(name, mode)
        }
        try {
            val store = BranchLabelStore(fixture)
            coroutineScope {
                repeat(32) { i ->
                    launch(Dispatchers.IO) {
                        store.setConversationModelLock("chat$i", "p", "model$i")
                        store.setLabel("m$i", "branch$i")
                        if (i % 2 == 0) store.clearConversationModelLock("chat$i")
                    }
                }
            }
            val reopened = BranchLabelStore(fixture)
            repeat(32) { i ->
                val expected = if (i % 2 == 0) null else ConversationModelLock("p", "model$i")
                assertEquals(expected, reopened.modelLockFor("chat$i"))
                assertEquals("branch$i", reopened.labelFor("m$i"))
            }
        } finally {
            app.deleteSharedPreferences(name)
        }
    }
}
