package com.simplechat.app.medication

import android.content.SharedPreferences
import androidx.annotation.WorkerThread
import java.io.File
import java.io.IOException

/** 始终写入新文件，空间不足时只清理这次写出的残片。 */
@WorkerThread
internal fun File.writeCheckInImage(prefix: String, bytes: ByteArray): String {
    if (!isDirectory && !mkdirs() && !isDirectory) throw IOException("Cannot create image directory")
    val image = File.createTempFile("$prefix-", ".jpg", this)
    try {
        image.writeBytes(bytes)
        return image.name
    } catch (error: IOException) {
        image.delete()
        throw error
    }
}

/**
 * 照片索引只在 IO 线程提交。SharedPreferences 在写盘前已更新内存，
 * 写盘失败时也要还原这些键，避免下一次保存把失败的替换一同写回。
 */
@WorkerThread
internal fun SharedPreferences.commitPhotoIndex(vararg changes: Pair<String, Set<String>>): Boolean {
    val previous = changes.map { (key, _) -> key to getStringSet(key, null) }
    val editor = edit()
    for ((key, values) in changes) editor.putStringSet(key, values)
    if (editor.commit()) return true
    val rollback = edit()
    for ((key, values) in previous) rollback.putStringSet(key, values)
    rollback.apply()
    return false
}
