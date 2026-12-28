package com.simplechat.app.ui

import kotlin.math.cos
import kotlin.math.sin

/** Timing and page geometry from the B greeting, in the coordinate system of the live window. */
internal object SplashIntroSpec {
    const val GlowMs = 160L
    const val PeekMs = 540L
    const val TurnStartMs = 1536L
    const val EndMs = 2066L
    const val SkipDurationMs = 240L

    private fun fraction(timeMs: Long) =
        ((timeMs - TurnStartMs).toFloat() / (EndMs - TurnStartMs)).coerceIn(0f, 1f)

    fun turnProgress(elapsedMs: Long, skipAtMs: Long? = null): Float {
        val natural = fraction(elapsedMs)
        val t = if (skipAtMs == null || elapsedMs <= skipAtMs) {
            natural
        } else {
            // Anchor the shortcut at the tap, even if the next frame arrives late.
            val from = fraction(skipAtMs)
            val skip = ((elapsedMs - skipAtMs).toFloat() / SkipDurationMs).coerceAtMost(1f)
            maxOf(natural, from + (1f - from) * skip)
        }
        return t * t * (3f - 2f * t)
    }

    fun artScale(width: Float, height: Float) = minOf(width / 390f, height / 468f)

    data class Fold(val radians: Float, val distance: Float)

    fun fold(width: Float, height: Float, progress: Float): Fold {
        val angle = .39f - .125f * progress
        val corner = width * sin(angle) + height * cos(angle)
        return Fold(angle, corner * (1f - progress) - 10f * artScale(width, height) * progress)
    }
}
