package com.simplechat.app.medication

import android.app.WallpaperManager
import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 奖励图设成哪里的壁纸。 */
internal enum class WallpaperTarget { LOCK, HOME, BOTH }

/** 设壁纸的结果，界面据此弹不同的提示。 */
internal enum class WallpaperResult { DONE, UNSUPPORTED, FAILED }

/**
 * 把奖励图设成壁纸。存下来的图已经是竖屏 9:16、长边 1920，直接交给系统裁切。
 *
 * 用 [WallpaperManager.setStream] 而不是先解码成 Bitmap：系统自己按屏幕尺寸采样，省一份大图内存。
 */
internal object RewardWallpaper {

    suspend fun set(context: Context, file: File, target: WallpaperTarget): WallpaperResult = withContext(Dispatchers.IO) {
        val manager = WallpaperManager.getInstance(context.applicationContext)
        // 部分定制系统 / 设备策略（工作资料、儿童模式）不允许应用改壁纸
        if (!manager.isWallpaperSupported || !manager.isSetWallpaperAllowed) return@withContext WallpaperResult.UNSUPPORTED
        val which = when (target) {
            WallpaperTarget.LOCK -> WallpaperManager.FLAG_LOCK
            WallpaperTarget.HOME -> WallpaperManager.FLAG_SYSTEM
            WallpaperTarget.BOTH -> WallpaperManager.FLAG_LOCK or WallpaperManager.FLAG_SYSTEM
        }
        try {
            // 返回 0 = 系统没接受（文档：失败时为 0）
            val id = file.inputStream().use { manager.setStream(it, null, true, which) }
            if (id == 0) WallpaperResult.FAILED else WallpaperResult.DONE
        } catch (_: Exception) {
            WallpaperResult.FAILED
        }
    }
}
