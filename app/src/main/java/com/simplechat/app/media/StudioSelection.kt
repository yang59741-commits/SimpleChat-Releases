package com.simplechat.app.media

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf

/** 只在本机记住浏览位置，聊天分支由用户显式选用。 */
internal class StudioSelection(
    private val preferences: SharedPreferences,
    private val conversationId: String?,
) {
    private val pins = mutableStateMapOf<String, Pair<String, String>>()
    private fun key(group: StudioTurnGroup) = "variant.$conversationId.${group.key}"

    fun current(group: StudioTurnGroup): ImageGeneration {
        if (group.variants.size == 1) return group.primary
        val name = key(group)
        val pin = pins[group.key] ?: preferences.getString(name, null)?.let {
            it to preferences.getString("$name.latest", null).orEmpty()
        }
        return group.displayVariant(pin)
    }

    fun select(group: StudioTurnGroup, record: ImageGeneration) {
        val name = key(group)
        pins[group.key] = record.id to group.latest.id
        preferences.edit().putString(name, record.id).putString("$name.latest", group.latest.id).apply()
    }

    fun removed(group: StudioTurnGroup, record: ImageGeneration) {
        val current = current(group)
        val rest = group.variants.filterNot { it.id == record.id }
        if (rest.size > 1 && current.id != record.id) {
            select(group.copy(variants = rest), current)
        } else {
            pins.remove(group.key)
            val name = key(group)
            preferences.edit().remove(name).remove("$name.latest").apply()
        }
    }
}
