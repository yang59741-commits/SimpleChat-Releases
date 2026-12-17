package com.simplechat.app.ui.common

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 文件本身表示已启用，取消应用无需回写任何原素材。 */
internal class CharacterOverrideFile(dir: File) {
    val file = File(dir, "character.png")
    val version: Long get() = if (file.isFile && file.length() > 0L) file.lastModified().coerceAtLeast(1L) else 0L

    fun clear(): Boolean = !file.exists() || file.delete()
}

internal fun writeCharacterFile(file: File, encode: (OutputStream) -> Boolean): Boolean {
    val temp = File(file.parentFile, "${file.name}.tmp")
    return try {
        file.parentFile?.mkdirs()
        if (!temp.outputStream().use(encode) || temp.length() == 0L) return false
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        true
    } catch (_: IOException) {
        false
    } finally {
        temp.delete()
    }
}
