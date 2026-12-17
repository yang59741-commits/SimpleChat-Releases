package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatDraft
import com.simplechat.app.data.ChatDraftStore
import com.simplechat.app.db.DraftEntity
import com.simplechat.app.system.ExternalShareParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SubmittedChatInput(val text: String, val attachments: List<Attachment>, val editingId: String?) {
    /** null 表示等待落库期间编辑器已变化，保留用户正在编辑的整份内容。 */
    fun remainingDraft(current: SubmittedChatInput, draftBeforeEdit: String): String? =
        if (current != this) null else if (editingId == null) "" else draftBeforeEdit
}

internal class ChatComposer(var key: String) {
    val input = mutableStateOf("")
    val pending = mutableStateOf<List<Attachment>>(emptyList())
    val editing = mutableStateOf<UiMessage?>(null)
    val beforeEdit = mutableStateOf("")
    val beforeEditAttachments = mutableStateOf<List<Attachment>>(emptyList())
    val aiEditing = mutableStateOf<UiMessage?>(null)
    val aiEditText = mutableStateOf("")
    var imageImportProgress by mutableStateOf<Pair<Int, Int>?>(null)
    val importingImages: Boolean get() = imageImportProgress != null
    var fileImportProgress by mutableStateOf<Pair<Int, Int>?>(null)
    val importingOriginal: Boolean get() = fileImportProgress != null
    var loaded by mutableStateOf(false)
    var savedKey = key
    var saved = ChatDraft()

    // 编辑历史消息期间，原本待发送的内容和新收到的分享仍属于输入草稿。
    val draftText get() = if (editing.value == null) input.value else beforeEdit.value
    val draftAttachments get() = if (editing.value == null) pending.value else beforeEditAttachments.value

    fun restore(previous: ChatDraft) {
        val text = if (editing.value == null) input else beforeEdit
        val files = if (editing.value == null) pending else beforeEditAttachments
        if (text.value.isEmpty()) text.value = previous.text
        if (previous.attachments.isNotEmpty()) files.value = previous.attachments + files.value
        saved = previous
        loaded = true
    }
}

internal class ChatDraftController(
    private val scope: CoroutineScope,
    private val store: ChatDraftStore,
    private val onError: (Exception) -> Unit,
) {
    private val composers = mutableStateMapOf<String, ChatComposer>()
    private val lock = Mutex()

    fun hasDraft(id: String): Boolean? = composers[id]?.takeIf { it.loaded }?.let {
        it.draftText.isNotEmpty() || it.draftAttachments.isNotEmpty()
    }

    fun composerFor(key: String): ChatComposer = composers.getOrPut(key) {
        ChatComposer(key).also { composer ->
            scope.launch {
                lock.withLock { composer.restore(store.load(key)) }
            }
        }
    }

    fun insertSharedContent(target: ChatComposer, text: String, attachments: List<Attachment>) {
        scope.launch {
            snapshotFlow { target.loaded }.first { it }
            val editing = target.editing.value != null
            val draft = if (editing) target.beforeEdit else target.input
            if (text.isNotBlank()) {
                val sticker = attachedDraftSticker(draft.value)
                val body = if (sticker == null) draft.value else draft.value.removeSuffix(sticker.token).removeSuffix("\n")
                draft.value = withDraftSticker(ExternalShareParser.mergeIntoDraft(body, text), sticker)
            }
            val pending = if (editing) target.beforeEditAttachments else target.pending
            pending.value = pending.value + attachments
            flush(target)
        }
    }

    fun saveNewTitle(title: String?) = write { store.saveTitle(DraftEntity.NewConversation, title) }

    fun move(previous: String, id: String) {
        val composer = composers.remove(previous) ?: return
        composer.key = id
        composers[id] = composer
        flush(composer)
    }

    /** 在锁内读取最新输入，确保暂停和离开页面触发的保存不会覆盖发送后的清空。 */
    fun flush(composer: ChatComposer, removed: List<Attachment> = emptyList()) = write {
        if (!composer.loaded) return@write
        val key = composer.key
        val draft = ChatDraft(composer.draftText, composer.draftAttachments)
        val from = composer.savedKey.takeUnless { it == key }
        if (from != null || draft != composer.saved) {
            val changed = draft.attachments.takeIf { from != null || it != composer.saved.attachments }
            store.save(key, draft.text, changed, moveFrom = from)
            composer.savedKey = key
            composer.saved = draft
        }
        // 先提交草稿再释放暂存文件。编辑期间隐藏的原草稿也可能持有引用。
        if (removed.isNotEmpty()) store.releaseOriginals(removed.filterNot {
            it in composer.pending.value || it in composer.beforeEditAttachments.value
        })
    }

    private fun write(action: suspend () -> Unit) {
        scope.launch {
            try {
                lock.withLock { action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onError(error)
            }
        }
    }
}
