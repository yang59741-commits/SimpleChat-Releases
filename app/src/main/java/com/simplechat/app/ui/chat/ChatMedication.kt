package com.simplechat.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.medication.MedicationNudge
import com.simplechat.app.medication.MedicationStatus
import com.simplechat.app.medication.MedicationStore
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

internal class ChatMedication(private val medicationStore: MedicationStore) {
    /**
     * 当前的打卡状态。每 30 秒按当前时刻重算一次 —— 「过了提醒时间」是时间推着走的，
     * 不会有任何存储变化来通知。
     */
    var status by mutableStateOf<MedicationStatus?>(null)
        private set

    /** 选了「这次先回答」：这个时刻之前发消息不再弹窗。 */
    private var medicationBypassUntil = 0L

    /** 已经让模型夸过的那次打卡（时间戳），同一次打卡只夸一次。 */
    private var medicationPraisedAt: Long? = null
    private val medicationRemindedUntil = mutableMapOf<String?, Long>()

    fun observe(scope: CoroutineScope) {
        scope.launch {
            val ticker = flow {
                while (true) {
                    emit(Unit)
                    delay(MEDICATION_TICK_MS)
                }
            }
            combine(medicationStore.flow, ticker) { state, _ -> MedicationNudge.status(state, ZonedDateTime.now()) }
                .distinctUntilChanged()
                .collect { status = it }
        }
    }

    /** 现在就读一次（不等 30 秒的节拍）：发消息前的判断要以这一刻为准。 */
    private fun medicationNow(): MedicationStatus =
        MedicationNudge.status(medicationStore.read(), ZonedDateTime.now()).also { status = it }

    /** 发消息前要不要先拦下来去打卡。拦下时输入框里的内容不动，由界面弹窗。 */
    fun shouldHoldForMedication(): Boolean =
        MedicationNudge.shouldHold(medicationNow(), System.currentTimeMillis(), medicationBypassUntil)

    /** 「这次先回答」：一段时间内不再弹窗，但模型仍会先提醒一句。 */
    fun bypassMedicationGate() {
        medicationBypassUntil = System.currentTimeMillis() + MedicationNudge.BYPASS_MS
    }

    /** 附加给模型的打卡提示；夸奖只给一次。 */
    fun medicationPrompt(currentConversationId: String?): String? {
        val status = medicationNow()
        val now = System.currentTimeMillis()
        medicationRemindedUntil.entries.removeAll { it.value <= now }
        if (status.overdue && (now < medicationBypassUntil || currentConversationId in medicationRemindedUntil)) return null
        val prompt = MedicationNudge.prompt(status, now, medicationPraisedAt)
        if (prompt != null && status.overdue) medicationRemindedUntil[currentConversationId] = now + MedicationNudge.BYPASS_MS
        if (prompt != null && !status.overdue) medicationPraisedAt = status.record?.at
        return prompt
    }
}

/** 打卡状态按时间重算的间隔。 */
private const val MEDICATION_TICK_MS = 30_000L
