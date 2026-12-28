package com.simplechat.app.ui.adventure

import java.io.OutputStream
import java.util.concurrent.CancellationException

internal fun writeAdventureExport(payload: String, open: () -> OutputStream?): Boolean {
    return try {
        val output = open() ?: return false
        output.bufferedWriter().use { it.write(payload) }
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // A document provider may fail while opening, writing or closing the destination.
        false
    }
}
