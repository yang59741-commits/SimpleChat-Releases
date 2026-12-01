package com.simplechat.app.ui.markdown

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import com.hrm.latex.renderer.Latex
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme
import com.simplechat.app.ui.theme.WenKai
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal val LocalFormulaRenderer = staticCompositionLocalOf<FormulaRenderer?> { null }

internal class PreparedFormula(val inline: InlineTextContent?)

/** Each instance owns one library measurer and one rendering environment. The parser, text
 * measurer and internal layout caches are mutable, so only one worker may use them at a time. */
internal class FormulaRenderer(
    private val worker: Mutex = Mutex(),
    private val measure: (String, Boolean) -> InlineTextContent?,
) {
    private data class Key(val tex: String, val display: Boolean)
    private val cache = LinkedHashMap<Key, PreparedFormula>(16, 0.75f, true)

    fun cached(tex: String, display: Boolean): PreparedFormula? =
        synchronized(cache) { cache[Key(tex, display)] }

    suspend fun prepare(tex: String, display: Boolean): PreparedFormula {
        cached(tex, display)?.let { return it }
        return withContext(Dispatchers.Default) {
            worker.withLock {
                cached(tex, display) ?: PreparedFormula(measure(tex, display)).also { prepared ->
                    synchronized(cache) {
                        if (cache.size >= 128) cache.remove(cache.keys.first())
                        cache[Key(tex, display)] = prepared
                    }
                }
            }
        }
    }

    suspend fun warm(part: MathPart) {
        when (part) {
            is MathPart.Display -> prepare(part.tex, display = true)
            is MathPart.Prose -> part.formulas.values.forEach { prepare(it, display = false) }
        }
    }
}

@Composable
internal fun ProvideFormulaRendering(content: @Composable () -> Unit) {
    val resolver = LocalFontFamilyResolver.current
    LaunchedEffect(resolver) {
        withContext(Dispatchers.Default) {
            try {
                resolver.preload(WenKai)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IllegalStateException) {
                Log.w("ChatTypography", "Unable to preload the bundled text font", failure)
            }
        }
    }
    val renderer = rememberFormulaRenderer()
    CompositionLocalProvider(LocalFormulaRenderer provides renderer, content = content)
}

@Composable
private fun rememberFormulaRenderer(): FormulaRenderer {
    val scheme = MaterialTheme.colorScheme
    val systemDark = isSystemInDarkTheme()
    val inline = remember(scheme.onSurface) {
        LatexConfig(fontSize = LatexFontSize, theme = LatexTheme.light(scheme.onSurface, Color.Transparent))
    }
    val display = rememberDisplayConfig()
    // This starts the library's shared KaTeX font loader. Its completion, density/font scale,
    // resolver and layout direction all invalidate the library measurer and this result cache.
    val measurer = rememberLatexMeasurer(inline)
    // A colour or font update can replace the result cache while the previous environment
    // finishes a measurement using the same underlying Compose TextMeasurer.
    val worker = remember { Mutex() }
    return remember(measurer, display, inline, systemDark) {
        FormulaRenderer(worker) { tex, block -> measurer.inlineContent(tex, if (block) display else inline, systemDark) }
    }
}

@Composable
private fun rememberDisplayConfig(): LatexConfig {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme) { LatexConfig(fontSize = LatexFontSize, theme = LatexTheme.material3(scheme)) }
}

@Composable
internal fun rememberFormulaInlineContent(formulas: Map<Char, String>): Map<String, InlineTextContent> {
    val renderer = LocalFormulaRenderer.current ?: rememberFormulaRenderer()
    var entries by remember(renderer, formulas) {
        mutableStateOf(formulas.mapNotNull { (id, tex) ->
            renderer.cached(tex, false)?.inline?.let { id.toString() to it }
        }.toMap())
    }
    if (entries.size != formulas.size) LaunchedEffect(renderer, formulas) {
        val prepared = formulas.mapNotNull { (id, tex) ->
            renderer.prepare(tex, false).inline?.let { id.toString() to it }
        }.toMap()
        if (entries != prepared) entries = prepared
    }
    return entries
}

@Composable
internal fun DisplayFormula(tex: String, modifier: Modifier) {
    val renderer = LocalFormulaRenderer.current ?: rememberFormulaRenderer()
    var result by remember(renderer, tex) { mutableStateOf(renderer.cached(tex, true)) }
    if (result == null) LaunchedEffect(renderer, tex) { result = renderer.prepare(tex, true) }
    Box(modifier, propagateMinConstraints = true) {
        val prepared = result
        when {
            prepared == null -> {
                // Latex 1.7.3 draws an empty document with 0.10 em canvas padding on each edge vertically.
                val height = with(LocalDensity.current) { (LatexFontSize.toPx() * 0.20f).toDp() }
                Spacer(Modifier.fillMaxWidth().height(height).background(MaterialTheme.colorScheme.surface))
            }
            prepared.inline == null -> Latex(tex, config = rememberDisplayConfig())
            else -> prepared.inline.children(tex)
        }
    }
}
