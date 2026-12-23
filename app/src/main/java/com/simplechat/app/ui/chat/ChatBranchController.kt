package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.data.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

internal class ChatBranchController(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val repository = chat.repository

    /** 迷你分支树当前快照（打开右侧「分支树」页签时按需刷新）。 */
    var branchTree by mutableStateOf<BranchTreeSnapshot?>(null)
        private set

    fun clear() {
        branchTree = null
    }

    /** 刷新当前会话的迷你分支树（含未激活历史分支、自定义分支名与持久化口语摘要）。 */
    fun refreshBranchTree() {
        val convId = currentConversationId
        if (convId == null) {
            branchTree = null
            return
        }
        chat.scope.launch {
            val (rows, digests) = coroutineScope {
                val rowsDeferred = async { runCatching { repository.loadBranchTreeRows(convId) }.getOrDefault(emptyList()) }
                val digestsDeferred = async { runCatching { repository.loadBranchTreeDigests(convId) }.getOrDefault(emptyMap()) }
                rowsDeferred.await() to digestsDeferred.await()
            }
            if (currentConversationId != convId) return@launch
            val labels = chat.branchLabelStore?.labels?.value.orEmpty()
            branchTree = BranchTreeModel.build(rows, labels, digests)
        }
    }

    /** 在分支树里点击任意节点：激活它所在整条祖先路径并跳转到该消息。 */
    fun switchToBranch(messageId: String) {
        if (chat.isStreaming) return
        val convId = currentConversationId ?: return
        chat.scope.launch {
            repository.revealMessage(convId, messageId)
            chat.conversations.reloadPath(convId)
            chat.conversations.requestMessageJump(convId, messageId)
            refreshBranchTree()
        }
    }

    /** 为分支树里的任意消息节点命名（留空清除）。 */
    fun renameBranch(messageId: String, label: String?) {
        chat.branchLabelStore?.setLabel(messageId, label)
        refreshBranchTree()
    }

    /** 删除一条消息 —— 连同它的整棵子树。 */
    fun deleteMessage(target: UiMessage) {
        if (chat.isStreaming) return
        val conversationId = currentConversationId ?: return
        chat.scope.launch {
            chat.speechCondenser?.invalidate(target.id)
            repository.deleteMessage(target.id)
            chat.context.forgetConversation(conversationId)
            chat.conversations.reloadPath(conversationId)
        }
    }

    /**
     * 「从这里新建对话」（§21）。
     *
     * 把活跃路径到 [target] 为止的一段复制成一个**独立新会话**，然后打开它。
     * **原会话一个字节不动** —— 想回头，它就在列表里躺着。
     *
     * 这是**会话之间**的动作；会话**内部**的分支由「重新生成 / 编辑重发」覆盖
     * （它俩是同一个父节点下的兄弟，靠 `‹ n/m ›` 切）—— 那件事不需要再开一个入口。
     */
    fun forkFrom(target: UiMessage) {
        if (chat.isStreaming || chat.generation.submitting) return
        val conversationId = currentConversationId ?: return
        val settled = chat.replies.pendingReplies(conversationId).mapValues { it.value.message }.filterValues { !it.streaming }
        chat.scope.launch {
            try {
                val newId = chat.memory.pauseWriteLock.withLock { repository.forkConversation(target.id, settled) } ?: return@launch
                if (currentConversationId == conversationId) chat.conversations.openConversation(newId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (currentConversationId == conversationId) chat.banner = error.userMessage()
            }
        }
    }

    /**
     * 切到同父的另一个版本。
     *
     * 路径会**整段重建** —— 旧分支的下游跟着回来，新分支的下游跟着消失。
     * 这就是"分支切换"在树模型下的天然行为。
     */
    fun switchVariant(target: UiMessage, variantIndex: Int) {
        if (chat.isStreaming) return
        val conversationId = currentConversationId ?: return
        if (variantIndex !in 0 until target.variantCount) return

        chat.scope.launch {
            val id = repository.messageIdAt(conversationId, target.parentId, variantIndex)
                ?: return@launch
            repository.activateVariant(id, conversationId, target.parentId)
            chat.conversations.reloadPath(conversationId)
        }
    }
}
