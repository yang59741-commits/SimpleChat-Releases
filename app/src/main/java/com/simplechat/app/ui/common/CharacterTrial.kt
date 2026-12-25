package com.simplechat.app.ui.common

import android.graphics.Bitmap
import com.simplechat.app.data.Attachment
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class CharacterTrial(val bitmap: Bitmap, val reference: Attachment, val style: String) {
    // 只在本次预览期间复用已付费的成图。取消或网络中断后可继续画剩下的部分。
    val completed = linkedMapOf<CharacterAssetSlot, Bitmap>()
}

internal val trialSlot = CharacterAssetSlot.AVATAR_DAY
internal val remainingCharacterSlots = (CharacterAssetSlot.AvatarSlots +
    CharacterAssetSlot.SplashSlots + CharacterAssetSlot.DrawerSlots).filterNot { it == trialSlot }

/** 等其余图都画完再替换。试画与待用素材按最终的 512px 尺寸保留，绘制中断不会改动现有形象。 */
internal suspend fun <T> applyCharacterTrial(
    sample: T,
    wholeSet: Boolean,
    completed: MutableMap<CharacterAssetSlot, T> = linkedMapOf(),
    draw: suspend (CharacterAssetSlot, Int) -> T,
    save: suspend (CharacterAssetSlot, T) -> Unit,
) {
    if (wholeSet) remainingCharacterSlots.filterNot(completed::containsKey).forEachIndexed { index, slot ->
        currentCoroutineContext().ensureActive()
        completed[slot] = draw(slot, index + 1)
    }
    currentCoroutineContext().ensureActive()
    // 一旦开始写入，完成这次本地替换，避免中途取消只应用了部分素材。
    withContext(NonCancellable) {
        save(trialSlot, sample)
        if (wholeSet) for (slot in remainingCharacterSlots) save(slot, completed.getValue(slot))
    }
}
