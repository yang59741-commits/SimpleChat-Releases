package com.simplechat.app.benchmark

import android.os.Bundle
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.simplechat.app.App
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourCompleted
import com.simplechat.app.zine.journalPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only the isolated benchmark APK includes this setup activity. */
class SeedActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val port = intent.getIntExtra("port", 0)
        require(port in 1..65535)
        val container = (application as App).container
        lifecycleScope.launch {
            // The fixture represents a returning reader. First-run tour dialogs otherwise
            // intercept the benchmark's clicks after a clean install or a data reset.
            withContext(Dispatchers.IO) {
                val editor = journalPrefs().edit().putBoolean("met", true)
                TourChapter.entries.forEach { editor.putInt("tour.page.${it.name}", TourCompleted) }
                check(editor.commit())
                container.medicationStore.skipGoalGuide()
            }
            NetworkRouting.save(NetworkPreferences(chat = "SYSTEM"))
            container.settingsStore.apply {
                setProvider("CUSTOM", "http://127.0.0.1:$port/v1", "fixture")
                setApiKey("local-benchmark")
                setApiStyle("OPENAI")
                setWebSearch(false)
                setLanguage(AppLanguage.EN.name)
            }
            LocaleHelper.onLanguageChanged(AppLanguage.EN)
            val db = container.database
            val now = System.currentTimeMillis()
            db.withTransaction {
                val id = "benchmark-conversation"
                val messages = List(80) { i ->
                    val content = when {
                        i == 79 -> "Fixture tail"
                        i % 2 == 0 -> "第 ${i / 2 + 1} 组练习：请检查这段文字。"
                        i % 8 == 1 -> "公式示意：\n\n$$ x^2 + y^2 = z^2 $$"
                        i % 8 == 3 -> "```mermaid\ngraph TD\n    A --> B\n    B --> C\n```"
                        else -> "### Reading notes $i\n\n" + "纸上的字和 English words 穿插排列。".repeat(8)
                    }
                    MessageEntity(
                        id = "fixture-$i", conversationId = id,
                        parentId = if (i == 0) MessageEntity.ROOT_PARENT else "fixture-${i - 1}",
                        variantIndex = 0, active = true,
                        role = if (i % 2 == 0) "user" else "assistant",
                        content = content, createdAt = now + i,
                    )
                }
                db.conversationDao().delete(id)
                db.conversationDao().upsert(ConversationEntity(
                    id = id, title = "Performance fixture", mode = "CREATIVE", provider = "CUSTOM",
                    model = "fixture", createdAt = now, updatedAt = now,
                ))
                db.messageDao().upsertAll(messages)
            }
            setContentView(TextView(this@SeedActivity).apply { text = "Fixture ready" })
        }
    }
}
