package com.simplechat.app.media

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder

abstract class SpeechCondenserFixture {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    protected val defaultStored = StoredSettings(
        providerId = ProviderKind.CUSTOM.name,
        baseUrl = "https://gateway.example.test/v1",
        apiKey = "test-key",
        modelId = "deepseek-flash",
        apiStyleId = "OPENAI",
    )
    protected val defaultModel = ModelCatalog.find(ProviderKind.DEEPSEEK, "deepseek-flash")
    protected val longReply = "这是一段用于测试后台语音口语精简的长回复正文。".repeat(20)

    protected fun testScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    protected suspend fun CoroutineScope.awaitIdle() {
        val owner = coroutineContext.job
        withTimeout(3_000L) {
            // 入队任务可能另起一个同级精简任务，需连同后启动的任务一起等完。
            while (true) {
                val pending = owner.children.firstOrNull() ?: break
                pending.join()
            }
        }
    }
}
