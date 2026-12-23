package com.simplechat.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.medication.MedicationCapture
import com.simplechat.app.medication.MedicationCaptureResult
import com.simplechat.app.medication.MedicationGateDialog
import com.simplechat.app.medication.message
import com.simplechat.app.medication.rememberMedicationCapture
import com.simplechat.app.settings.assistant.SettingsTriggerParser
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 草稿切换和编辑切换会替换录音任务与链接读取状态，附件提示由页面负责清除。 */
internal class ChatScreenDraft(
    val composerKey: String,
    val composer: ChatComposer,
    val editId: String?,
    val draftScope: CoroutineScope,
    val voiceInput: ChatVoiceInput,
    val fetchingWebUrlState: MutableState<String?>,
    notice: MutableState<String?>,
) {
    var attachError by notice

    /** 收起「修改输入」并还原编辑前的草稿。 */
    fun cancelEdit(vm: ChatViewModel) {
        val edited = composer.pending.value
        composer.editing.value = null
        composer.input.value = composer.beforeEdit.value
        composer.pending.value = composer.beforeEditAttachments.value
        composer.beforeEditAttachments.value = emptyList()
        if (edited.any(Attachment::isOriginal)) vm.flushComposer(composer, edited)
    }
}

internal class ChatCheckInState(
    gate: MutableState<Boolean>,
    resume: MutableState<Boolean>,
    notice: MutableState<String?>,
    success: MutableState<Boolean>,
    rewardDay: MutableState<LocalDate?>,
) {
    var medicationGateOpen by gate
    var sendAfterCheckIn by resume
    var medicationNotice by notice
    var checkInSucceeded by success
    var capturedRewardDay by rewardDay
}

internal class ChatSendActions(
    val medicationCapture: MedicationCapture,
    val submitInput: () -> Unit,
    val onSendPressed: () -> Unit,
    val pickSticker: (AlieSticker) -> Unit,
)

@Composable
internal fun rememberChatSubmission(
    vm: ChatViewModel,
    appContainer: AppContainer,
    draft: ChatScreenDraft,
    controls: ChatInteractions,
    scroll: ChatScrollState,
    scope: CoroutineScope,
    checkIn: ChatCheckInState,
    onOpenSettingsAssistant: (String?) -> Unit,
): ChatSendActions {
    val composer = draft.composer
    val context = LocalContext.current
    val stickerStore = appContainer.settingsStore

    /**
     * 「保存并发送」。
     *
     * **不需要二次确认**：树模型下旧的那条（连同它整棵子树）原样留在旧分支里，
     * 一条都不会丢。想回到旧分支，切一下版本就行。
     */
    fun requestResend(target: UiMessage, text: String, attachments: List<Attachment>, onStored: () -> Unit) {
        // 编辑并重发 = 从这条起重建路径，下游换成一条空的流式回复 → 同「重新生成」，不锚
        scroll.detached = false
        vm.editMessage(target, text, resend = true, attachments = attachments, onStored = onStored)
    }

    /** 发出输入栏里的内容（新消息，或编辑中的那条「保存并发送」）。 */
    fun draftInputReady(): Boolean {
        if (draft.voiceInput.isRecording()) {
            android.widget.Toast.makeText(context, R.string.draft_wait_offline_voice, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        if (composer.importingImages) {
            android.widget.Toast.makeText(context, R.string.chat_image_import_wait, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        if (composer.importingOriginal) {
            android.widget.Toast.makeText(context, R.string.chat_original_import_wait, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        vm.originalFileError(composer.pending.value)?.let {
            draft.attachError = it
            return false
        }
        if (draft.fetchingWebUrlState.value != null) {
            android.widget.Toast.makeText(context, R.string.draft_wait_webpage, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    fun submitInput() {
        if (!draftInputReady()) return
        if (!composer.loaded || composer.key != vm.currentConversationId.orEmpty()) return
        val target = composer.editing.value
        val submitted = SubmittedChatInput(composer.input.value, composer.pending.value, target?.id)
        /*
         * 主动发消息 = "我要看新内容"：清掉"已离开底部"标记。
         *
         * ⚠️ **这里不能直接 `scrollToBottom()`** —— 消息是异步落库的，
         * 滚动发出时它还没进列表，下标 0 还是上一条回复；等它进来时
         * 下标整体后移，Compose 又按 key 把原条目钉住，于是人停在上条
         * 回复的结尾（实测就是这个 bug）。
         * 由 ChatScreenScroll 等消息进入列表后再跟底。
         */
        scroll.detached = false
        fun onStored() {
            attachedDraftSticker(submitted.text)?.let { sticker ->
                scope.launch { stickerStore.rememberSticker(sticker.id) }
            }
            val current = SubmittedChatInput(composer.input.value, composer.pending.value, composer.editing.value?.id)
            val remaining = submitted.remainingDraft(current, composer.beforeEdit.value) ?: return
            composer.input.value = remaining
            composer.editing.value = null
            composer.pending.value = if (target == null) emptyList() else composer.beforeEditAttachments.value
            composer.beforeEditAttachments.value = emptyList()
            vm.flushComposer(composer, submitted.attachments)
            scope.launch { if (composer.key == vm.currentConversationId.orEmpty()) controls.dismissInput() }
        }
        if (target != null) {
            requestResend(target, submitted.text, submitted.attachments, ::onStored)
        } else {
            vm.send(submitted.text, submitted.attachments, onStored = ::onStored)
        }
    }

    // ── 每日打卡联动 ──────────────────────────────────────
    /*
     * 过了提醒时间还没打卡：输入栏上方挂提醒条；严格模式下发消息先弹窗。
     * 弹窗里选「拍照打卡」→ 打卡成功后**刚才那条自动发出**（输入框里的内容一直没动）。
     */
    val medicationCapture = rememberMedicationCapture { result ->
        checkIn.checkInSucceeded = result is MedicationCaptureResult.Success
        checkIn.capturedRewardDay = (result as? MedicationCaptureResult.Success)?.day?.takeIf { appContainer.rewardStore.read().settings.enabled }
        if (result is MedicationCaptureResult.Success) appContainer.rewardEngine.prepare(result.day)
        val resume = checkIn.sendAfterCheckIn
        checkIn.sendAfterCheckIn = false
        checkIn.medicationNotice = if (result is MedicationCaptureResult.Success || !resume) {
            result.message(context)
        } else {
            Res.get(R.string.med_gate_kept, result.message(context))
        }
        if (result is MedicationCaptureResult.Success && resume &&
            (composer.input.value.isNotBlank() || composer.pending.value.isNotEmpty())
        ) {
            submitInput()
        }
    }
    LaunchedEffect(checkIn.medicationNotice) {
        if (checkIn.medicationNotice != null) {
            delay(6_000)
            checkIn.medicationNotice = null
        }
    }

    /** 发送键：严格模式下逾期未打卡先拦一下，其余照常发。 */
    fun onSendPressed() {
        if (!draftInputReady()) return
        if (composer.editing.value == null && composer.pending.value.isEmpty()) {
            val (typed, sticker) = splitDraft(composer.input.value)
            if (sticker == null) {
                SettingsTriggerParser.matchSubmitTrigger(typed)?.let { match ->
                    composer.input.value = ""
                    vm.flushComposer(composer)
                    controls.dismissInput()
                    controls.panels.close()
                    onOpenSettingsAssistant(match.initialPrompt)
                    return
                }
            }
        }
        if (vm.shouldHoldForMedication()) {
            controls.dismissInput()
            checkIn.medicationGateOpen = true
            return
        }
        submitInput()
    }

    fun pickSticker(sticker: AlieSticker) {
        if (!composer.loaded || composer.key != vm.currentConversationId.orEmpty()) return
        val (typed, currentSticker) = splitDraft(composer.input.value)
        val sendNow = !vm.isStreaming && typed.isBlank() &&
            composer.pending.value.isEmpty() &&
            currentSticker == null &&
            composer.editing.value == null
        composer.input.value = withDraftSticker(typed, sticker)
        controls.panels.close()
        if (sendNow) onSendPressed()
    }

    return ChatSendActions(medicationCapture, ::submitInput, ::onSendPressed, ::pickSticker)
}

@Composable
internal fun ChatMedicationGate(vm: ChatViewModel, checkIn: ChatCheckInState, send: ChatSendActions) {
    if (checkIn.medicationGateOpen) {
        vm.medication?.let { status ->
            MedicationGateDialog(
                status = status,
                onCheckIn = {
                    checkIn.medicationGateOpen = false
                    checkIn.sendAfterCheckIn = true
                    send.medicationCapture.launch()
                },
                onBypass = {
                    checkIn.medicationGateOpen = false
                    vm.bypassMedicationGate()
                    send.submitInput()
                },
                onDismiss = { checkIn.medicationGateOpen = false },
            )
        } ?: run { checkIn.medicationGateOpen = false }
    }
}
