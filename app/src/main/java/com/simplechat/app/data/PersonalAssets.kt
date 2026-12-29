package com.simplechat.app.data

import android.content.Context
import android.graphics.BitmapFactory
import com.simplechat.app.balance.BalanceSnapshotStore
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.balance.TokenLedgerEntry
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.mcp.McpProtocol
import com.simplechat.app.mcp.McpStore
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
data class BackupMcpEndpoint(
    val name: String,
    val url: String,
    val allowLanHttp: Boolean = false,
    val disabledTools: Set<String> = emptySet(),
) {
    companion object {
        fun from(name: String, url: String, allowLanHttp: Boolean = false, disabledTools: Set<String> = emptySet()): BackupMcpEndpoint? {
            val parsed = url.toHttpUrlOrNull() ?: return null
            // Custom path segments may be bearer tokens. Keep portable routes only.
            if (parsed.pathSegments.any { it.lowercase() !in setOf("", "mcp", "sse", "api", "v1", "v2", "http", "stream", "streamable-http") }) return null
            val clean = parsed.newBuilder().username("").password("").query(null).fragment(null).build().toString()
            if (!McpProtocol.isValidServerUrl(clean, allowLanHttp)) return null
            val label = name.trim().takeIf { it.isNotEmpty() && "://" !in it }?.take(120) ?: parsed.host
            return BackupMcpEndpoint(label, clean, allowLanHttp, disabledTools)
        }
    }
}

@Serializable
data class BackupPersonalAssets(
    val assistantName: String = "",
    val globalSystemPrompt: String = "",
    val defaultPreferences: String = "",
    val hasAvatar: Boolean = false,
    val themeMode: String = "SYSTEM",
    val accentColor: String = "PERSIMMON",
    val fontScale: Float = 1f,
    val followSystemFont: Boolean = true,
    val coldStartAnimation: Boolean = true,
    val language: String = "SYSTEM",
    val region: String = "",
    val voice: String = "",
    val voiceLabel: String = "",
    val endpoints: List<BackupMcpEndpoint> = emptyList(),
    val tokens: List<TokenLedgerEntry> = emptyList(),
    val images: List<ImageUsageEntry> = emptyList(),
    val balances: Map<String, String> = emptyMap(),
    val userDescription: String = "",
)

class PersonalAssetStore internal constructor(
    context: Context,
    private val settings: SettingsStore,
    private val mcp: McpStore,
    private val ledger: TokenLedgerStore,
) {
    private val avatar = File(context.filesDir, "assistant/avatar.png")
    private val balance = BalanceSnapshotStore(context)

    internal suspend fun snapshot(includeUsage: Boolean): BackupPersonalAssets? {
        val s = settings.flow.first()
        return BackupPersonalAssets(
            assistantName = s.assistantName, globalSystemPrompt = s.globalSystemPrompt, defaultPreferences = s.defaultPreferences,
            userDescription = s.userDescription,
            hasAvatar = s.assistantAvatarVersion > 0 && avatar.isFile,
            themeMode = s.themeModeId, accentColor = s.accentColorId, fontScale = s.fontScale,
            followSystemFont = s.followSystemFont, coldStartAnimation = s.coldStartAnimation, language = s.languageId,
            region = s.locationRegion, voice = s.ttsVoiceName, voiceLabel = s.ttsVoiceLabel,
            endpoints = mcp.backupEndpoints(),
            tokens = if (includeUsage) ledger.readSince(0L) else emptyList(),
            images = if (includeUsage) ledger.readImagesSince(0L) else emptyList(),
            balances = if (includeUsage) balance.backup() else emptyMap(),
        ).takeUnless { it == BackupPersonalAssets() }
    }

    internal suspend fun restore(input: BackupPersonalAssets, reader: ArchiveEntryReader?, conversationIds: Map<String, String>, messageIds: Map<String, String>): Pair<Int, Int> {
        var restored = settings.restorePersonalPreferences(input)
        var missing = 0
        if (input.hasAvatar && !avatar.exists() && settings.flow.first().assistantAvatarVersion == 0L) {
            val source = reader?.open(AVATAR_ENTRY)
            if (source == null) missing++ else source.use {
                avatar.parentFile!!.mkdirs()
                val partial = File.createTempFile("avatar-restore-", ".png", avatar.parentFile)
                try {
                    partial.outputStream().use { out ->
                        val buffer = ByteArray(8192)
                        var size = 0
                        while (true) {
                            val length = it.read(buffer)
                            if (length < 0) break
                            size += length
                            if (size > 8 * 1024 * 1024) break
                            out.write(buffer, 0, length)
                        }
                        if (size > 8 * 1024 * 1024) out.channel.truncate(0)
                    }
                    val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(partial.path, info)
                    if (info.outMimeType == "image/png" && info.outWidth in 1..4096 && info.outHeight in 1..4096 &&
                        !avatar.exists() && partial.renameTo(avatar)
                    ) {
                        settings.setAssistantAvatarVersion(System.currentTimeMillis())
                        restored++
                    } else missing++
                } finally { partial.delete() }
            }
        }
        restored += mcp.restoreEndpoints(input.endpoints)
        restored += ledger.restore(input.tokens.map { entry -> entry.copy(
            conversationId = conversationIds[entry.conversationId] ?: entry.conversationId,
            messageId = messageIds[entry.messageId] ?: entry.messageId,
        ) }, input.images)
        restored += balance.restore(input.balances)
        return restored to missing
    }

    internal companion object { const val AVATAR_ENTRY = "personal/assistant/avatar.png" }
}
