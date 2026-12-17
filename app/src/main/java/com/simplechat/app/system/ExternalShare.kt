package com.simplechat.app.system

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class ShareOrigin {
    SHARE,
    PROCESS_TEXT,
}

data class SharedStreamRef(
    val uriString: String,
    val mimeType: String? = null,
)

/**
 * 纯数据结构：从外部 Intent 提取出的分享或划词原始载荷（与 Android Framework 解耦，便于单测）。
 */
data class IncomingShareRequest(
    val id: String = UUID.randomUUID().toString(),
    val origin: ShareOrigin,
    val text: String = "",
    val streams: List<SharedStreamRef> = emptyList(),
    val truncatedCount: Int = 0,
) {
    val isEmpty: Boolean get() = text.isBlank() && streams.isEmpty()
}

/**
 * 附件流已在 Activity URI 授权有效期内落盘解码完毕后的就绪对象，供界面直接展示与填入。
 */
data class PreparedExternalShare(
    val id: String,
    val origin: ShareOrigin,
    val text: String,
    val attachments: List<Attachment> = emptyList(),
    val notes: List<String> = emptyList(),
    val failedCount: Int = 0,
) {
    val isEmpty: Boolean get() = text.isBlank() && attachments.isEmpty()
}

/** 划词即问与分享卡片的快捷一键指令。 */
enum class ShareQuickAction {
    EXPLAIN,
    TRANSLATE,
    SUMMARIZE,
}

object ExternalShareParser {

    const val MAX_SHARED_STREAMS = 12

    /**
     * 规范化外部传入的标题与正文：
     * 浏览器 / 微信 / B站分享常把标题同时塞进 `EXTRA_SUBJECT` 和 `EXTRA_TEXT`，这里自动去重并裁剪超长文本。
     */
    fun combineText(subject: String?, body: String?, maxChars: Int = AttachmentImport.TEXT_MAX_CHARS): String {
        val cleanSubject = subject?.trim().orEmpty()
        val cleanBody = body?.trim().orEmpty()
        val merged = when {
            cleanSubject.isEmpty() -> cleanBody
            cleanBody.isEmpty() -> cleanSubject
            cleanBody.contains(cleanSubject, ignoreCase = true) -> cleanBody
            else -> "$cleanSubject\n$cleanBody"
        }
        return if (merged.length <= maxChars) merged else merged.take(maxChars)
    }

    /** 把新分享的文本安全拼接到现有草稿后，绝不覆盖用户未发出的草稿。 */
    fun mergeIntoDraft(existingDraft: String, sharedText: String, maxChars: Int = AttachmentImport.TEXT_MAX_CHARS): String {
        val incoming = sharedText.trim().take(maxChars)
        if (incoming.isEmpty()) return existingDraft
        return if (existingDraft.isEmpty()) incoming else "$existingDraft\n\n$incoming"
    }

    /** 构造快捷提问的最终发送文本。 */
    fun buildQuickPrompt(action: ShareQuickAction, text: String, prefix: String): String {
        val body = text.trim()
        if (body.isEmpty()) return prefix.trim()
        return "${prefix.trim()}\n\n$body"
    }

    fun buildRequest(
        origin: ShareOrigin,
        subject: String?,
        text: String?,
        rawStreams: List<SharedStreamRef>,
    ): IncomingShareRequest? {
        val combinedText = combineText(subject, text)
        val distinctStreams = rawStreams.filter { it.uriString.isNotBlank() }.distinctBy { it.uriString }
        val kept = distinctStreams.take(MAX_SHARED_STREAMS)
        val truncated = (distinctStreams.size - kept.size).coerceAtLeast(0)
        val request = IncomingShareRequest(
            origin = origin,
            text = combinedText,
            streams = kept,
            truncatedCount = truncated,
        )
        return request.takeUnless { it.isEmpty }
    }
}

object ExternalShare {

    internal fun isExternalContent(scheme: String?, authority: String?, ownAuthorities: Set<String>): Boolean {
        val provider = authority?.substringAfterLast('@')
        return scheme == "content" && !provider.isNullOrEmpty() && provider !in ownAuthorities
    }

    /** Capture the caller of this particular launch while onNewIntent still has its caller token. */
    fun readGrantFor(activity: Activity, intent: Intent?, newIntent: Boolean): (Uri) -> Boolean {
        if (intent == null || (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE)) {
            return { false }
        }
        if (Build.VERSION.SDK_INT >= 35) {
            val caller = if (newIntent) activity.currentCaller else activity.initialCaller
            return { uri ->
                try {
                    caller.checkContentUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
                        PackageManager.PERMISSION_GRANTED
                } catch (_: SecurityException) {
                    false
                } catch (_: IllegalArgumentException) {
                    false
                }
            }
        }
        // Before API 35, bind the read grant to a URI carried in the grant-bearing part
        // of this Intent. An unrelated EXTRA_STREAM must not inherit an earlier URI grant.
        if (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return { false }
        val grantUris = extractClipUris(intent).toMutableSet().apply { intent.data?.let(::add) }
        return { uri ->
            uri in grantUris && activity.checkUriPermission(
                uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    /** 从系统分享（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`）或系统划词（`ACTION_PROCESS_TEXT`）提取请求。 */
    fun consumeIntent(intent: Intent?): IncomingShareRequest? {
        if (intent == null) return null
        val action = intent.action ?: return null
        val request = when (action) {
            Intent.ACTION_PROCESS_TEXT -> {
                val selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                ExternalShareParser.buildRequest(
                    origin = ShareOrigin.PROCESS_TEXT,
                    subject = null,
                    text = selected,
                    rawStreams = emptyList(),
                )
            }
            Intent.ACTION_SEND -> {
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                val streamUri = readSingleStream(intent)
                val refs = buildList {
                    if (streamUri != null) {
                        add(SharedStreamRef(streamUri.toString(), intent.type))
                    } else {
                        extractClipUris(intent).forEach { uri ->
                            add(SharedStreamRef(uri.toString(), intent.type))
                        }
                    }
                }
                ExternalShareParser.buildRequest(
                    origin = ShareOrigin.SHARE,
                    subject = subject,
                    text = text,
                    rawStreams = refs,
                )
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    ?: intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)
                        ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                        ?.joinToString("\n\n")
                val uris = readMultipleStreams(intent).ifEmpty { extractClipUris(intent) }
                val refs = uris.map { uri -> SharedStreamRef(uri.toString(), intent.type) }
                ExternalShareParser.buildRequest(
                    origin = ShareOrigin.SHARE,
                    subject = subject,
                    text = text,
                    rawStreams = refs,
                )
            }
            else -> null
        }

        if (request != null) {
            // 消费后清掉 action 与载荷，避免配置变更或重建 Activity 重复弹出。
            intent.action = Intent.ACTION_MAIN
            intent.removeExtra(Intent.EXTRA_PROCESS_TEXT)
            intent.removeExtra(Intent.EXTRA_TEXT)
            intent.removeExtra(Intent.EXTRA_SUBJECT)
            intent.removeExtra(Intent.EXTRA_STREAM)
            intent.clipData = null
        }
        return request
    }

    /**
     * 在外部 URI 临时读权限仍有效期间立刻解码并规范化所有附件。
     * 单个文件坏掉或超限时记录提示，不阻断同批其他文件或正文。
     */
    suspend fun prepare(context: Context, request: IncomingShareRequest, canRead: (Uri) -> Boolean,
                        onProgress: suspend (Int, Int) -> Unit = { _, _ -> }): PreparedExternalShare =
        withContext(Dispatchers.IO) {
            val attachments = mutableListOf<Attachment>()
            val notes = mutableListOf<String>()
            var failed = 0

            if (request.truncatedCount > 0) {
                notes += Res.get(R.string.share_truncated_note, ExternalShareParser.MAX_SHARED_STREAMS)
            }

            @Suppress("DEPRECATION")
            val ownAuthorities = if (request.streams.isEmpty()) emptySet() else {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS)
                    .providers.orEmpty().flatMap { it.authority.orEmpty().split(';') }.toSet()
            }
            for ((index, stream) in request.streams.withIndex()) {
                coroutineContext.ensureActive()
                onProgress(index + 1, request.streams.size)
                val uri = Uri.parse(stream.uriString)
                if (!isExternalContent(uri.scheme, uri.authority, ownAuthorities) || !canRead(uri)) {
                    failed++
                    notes += Res.get(R.string.share_item_error, index + 1, Res.get(R.string.share_stream_denied))
                    continue
                }
                val resolvedMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                    ?: stream.mimeType
                val isImageHint = resolvedMime?.startsWith("image/", ignoreCase = true) == true
                if (isImageHint) {
                    val imgResult = AttachmentImport.image(context, uri)
                    coroutineContext.ensureActive()
                    if (imgResult.isSuccess) {
                        attachments += imgResult.getOrThrow()
                    } else {
                        val docFallback = AttachmentImport.document(context, uri)
                        coroutineContext.ensureActive()
                        docFallback.onSuccess { imported ->
                            attachments += imported.attachments
                            imported.note?.let(notes::add)
                        }.onFailure { err ->
                            failed++
                            notes += Res.get(R.string.share_item_error, index + 1, err.userMessage())
                        }
                    }
                } else {
                    val docResult = AttachmentImport.document(context, uri)
                    coroutineContext.ensureActive()
                    if (docResult.isSuccess) {
                        val imported = docResult.getOrThrow()
                        attachments += imported.attachments
                        imported.note?.let(notes::add)
                    } else {
                        // 某些 App 把图片以 */* 分享过来：文档解析失败时兜底按图片试一次。
                        val imgFallback = AttachmentImport.image(context, uri)
                        coroutineContext.ensureActive()
                        imgFallback.onSuccess { attachments += it }
                            .onFailure {
                                failed++
                                notes += Res.get(R.string.share_item_error, index + 1, docResult.exceptionOrNull()?.userMessage()
                                    ?: Res.get(R.string.attach_read_failed))
                            }
                    }
                }
            }

            PreparedExternalShare(
                id = request.id,
                origin = request.origin,
                text = request.text,
                attachments = attachments,
                notes = notes.distinct(),
                failedCount = failed,
            )
        }

    @Suppress("DEPRECATION")
    private fun readSingleStream(intent: Intent): Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    } else {
        intent.getParcelableExtra(Intent.EXTRA_STREAM)
    }

    @Suppress("DEPRECATION")
    private fun readMultipleStreams(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }

    private fun extractClipUris(intent: Intent): List<Uri> {
        val clip = intent.clipData ?: return emptyList()
        return buildList {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let(::add)
            }
        }
    }
}
