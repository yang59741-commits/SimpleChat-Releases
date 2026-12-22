package com.simplechat.app.ui.markdown

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.ui.chat.copyToClipboard
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.theme.CodeTextStyle
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive

/**
 * Mermaid 图表。
 *
 * 与官方 Chat Demo 一样用 **WebView + mermaid.js**，而不是手写一个流程图渲染器：
 * mermaid 的语法族太多（流程图 / 时序图 / 甘特 / 状态 / 类图 / 饼图…），
 * 自己实现等于重写一个项目。
 *
 * ### 三条工程约束
 * 1. **脚本本地打包**，按图表语法从 assets 加载对应模块，不连 CDN ——
 *    这是个离线优先的客户端，而 CDN 在部分地区还会被挡。
 * 2. **只在真的出现 ```mermaid 时才会走到这里**（由 `CollapsibleCodeFence` 分派）。
 * 3. **`securityLevel: 'strict'`**：图形代码来自模型输出（不可信），
 *    必须禁止其中的脚本与点击事件。
 *
 * 内联预览首次加载完成后保存为透明位图；全屏视图独立加载并处理缩放手势。
 *
 * 所以这里**只用"加载中"表示还没好，绝不用超时判定失败**：
 * 曾经加过 1.8 秒看门狗，慢一点的图会先闪一段源码、再变回图，比白等更糟。
 * **只有页面真的报错**（语法错、脚本没加载）才退回源码，并且把原因写在上面 ——
 * 一块没有解释的白板是最坏的失败。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MermaidDiagram(
    code: String,
    modifier: Modifier = Modifier,
    fullScreen: Boolean = false,
    onWebView: (WebView?) -> Unit = {},
    onState: (failed: Boolean, clipped: Boolean) -> Unit = { _, _ -> },
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val palette = MermaidPalette(colors.card.cssHex(), scheme.onSurface.cssHex(), scheme.primary.cssHex(), colors.fieldBackground.cssHex())
    key(code, dark, palette, fullScreen) {
        if (fullScreen) {
            MermaidContent(code, dark, modifier, preview = null, visible = true, onWebView = onWebView, onState = onState, palette = palette)
        } else {
            var widthPx by remember { mutableIntStateOf(0) }
            val density = LocalDensity.current.density
            val viewport = LocalDiagramViewport.current
            var visible by remember(viewport) { mutableStateOf(false) }
            Box(
                modifier.fillMaxWidth()
                    .onSizeChanged { widthPx = it.width }
                    .onVisibilityChanged(minFractionVisible = 0f, viewportBounds = viewport) { visible = it },
            ) {
                if (widthPx > 0) {
                    val preview = remember(widthPx, density) { MermaidPreviewKey(code, dark, widthPx, density, palette) }
                    key(preview) { MermaidContent(code, dark, Modifier, preview, visible, onWebView, onState, palette) }
                } else {
                    MermaidLoading(Modifier.fillMaxWidth().height(LoadingHeight))
                }
            }
        }
    }
}

@Composable
private fun MermaidContent(
    code: String,
    dark: Boolean,
    modifier: Modifier,
    preview: MermaidPreviewKey?,
    visible: Boolean,
    onWebView: (WebView?) -> Unit,
    onState: (Boolean, Boolean) -> Unit,
    palette: MermaidPalette,
) {
    var snapshot by remember { mutableStateOf(preview?.let(MermaidSnapshots::get)) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(snapshot, failure) { onState(failure != null, snapshot?.clipped == true) }
    val image = snapshot
    if (failure != null) {
        MermaidFallback(code, failure, modifier)
    } else if (image != null) {
        Image(
            bitmap = image.bitmap,
            contentDescription = stringResource(R.string.mermaid_label),
            modifier = modifier.fillMaxWidth().height(image.heightCssPx.dp),
            contentScale = ContentScale.FillBounds,
        )
    } else {
        val scrolling = preview != null && LocalIsListScrolling.current
        val mayAttach = visible && !scrolling
        var attached by remember(mayAttach) { mutableStateOf(preview == null) }
        if (preview != null && mayAttach && !attached) {
            LaunchedEffect(preview) {
                delay(WebViewCreateDelayMs)
                // Another visible card may have finished rendering this diagram during the delay.
                snapshot = MermaidSnapshots.get(preview)
                attached = snapshot == null
            }
        }
        if (attached && rememberWebViewReady()) {
            MermaidWebView(code, dark, palette, modifier, preview, onWebView, { failure = it }, { onState(false, it) }) { result ->
                if (preview != null) MermaidSnapshots.put(preview, result)
                snapshot = result
            }
        } else {
            MermaidLoading(modifier.fillMaxWidth().height(LoadingHeight))
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MermaidWebView(
    code: String,
    dark: Boolean,
    palette: MermaidPalette,
    modifier: Modifier,
    preview: MermaidPreviewKey?,
    onWebView: (WebView?) -> Unit,
    onFailure: (String) -> Unit,
    onClipped: (Boolean) -> Unit,
    onSnapshot: (MermaidSnapshot) -> Unit,
) {
    val fullScreen = preview == null
    var heightCssPx by remember { mutableIntStateOf(0) }
    var ready by remember { mutableStateOf(false) }
    var pushed by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var measured by remember { mutableStateOf(IntSize.Zero) }

    fun push(view: WebView?) {
        if (view == null || webView !== view || !ready || pushed) return
        pushed = true
        // 用 JSON 生成字符串字面量：图形里的引号 / 换行会把手写的脚本打断
        val id = JsonPrimitive(((code.hashCode().toLong() shl 1) or (if (dark) 1 else 0)).toString())
        val theme = org.json.JSONObject().put("paper", palette.paper).put("ink", palette.ink)
            .put("accent", palette.accent).put("fill", palette.fill)
        val cached = if (fullScreen) MermaidSnapshots.svg(code, dark, palette) else null
        val script = "render(${JsonPrimitive(code)}, $dark, $id, $fullScreen, $theme, ${JsonPrimitive(cached)});"
        runCatching { view.evaluateJavascript(script, null) }
            .onFailure { onFailure(it.message ?: Res.get(R.string.mermaid_render_failed)) }
    }

    Box(modifier.fillMaxWidth()) {
        AndroidView(
            modifier = if (fullScreen) Modifier.fillMaxSize() else Modifier
                .fillMaxWidth()
                .height(if (heightCssPx > 0) heightCssPx.dp else LoadingHeight)
                .onSizeChanged { measured = it },
            factory = { context ->
                WebView(context).apply {
                    /*
                     * ⚠️ **软件图层。**
                     *
                     * 硬件加速下 WebView 在显示列表里挂一个 GL functor，渲染线程
                     * 画它时要取 surface —— 真机/模拟器上都实测到过
                     * `GLFunctorDrawable::onDraw → SkSurface::getCanvas()` 空指针直接
                     * SIGSEGV（模拟器是软件模拟 GPU，更容易中）。
                     *
                     * 内联 SVG 由该软件图层生成透明快照；只有全屏交互持续绘制 WebView。
                     */
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                    setBackgroundColor(AndroidColor.TRANSPARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    webViewClient = object : WebViewClient() {
                        // ES modules need a same-origin URL. Only packaged diagram assets
                        // are served here; the WebView keeps network/file access disabled.
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                            val uri = request.url
                            val path = uri.path.orEmpty()
                            val type = when {
                                path == "/view.html" -> "text/html"
                                path == "/viewport.js" || path == "/mermaid.esm.min.mjs" || DiagramModule.matches(path) -> "text/javascript"
                                else -> null
                            }
                            if (uri.scheme == "https" && uri.authority == AssetHost && type != null) {
                                val stream = try { context.assets.open("mermaid$path") } catch (_: java.io.FileNotFoundException) { null }
                                if (stream != null) return WebResourceResponse(type, "utf-8", stream)
                            }
                            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), null)
                        }
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest,
                        ): Boolean = true // 图形里不放链接；万一有，也不许跳走

                        override fun onPageFinished(view: WebView, url: String?) {
                            super.onPageFinished(view, url)
                            ready = true
                            push(view)
                        }
                    }
                    // JS 的 console 与未捕获异常都进 logcat：真机排查只有这一个入口
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                            Log.d(MermaidLogTag, "${message.messageLevel()} ${message.message()}")
                            return true
                        }
                    }
                    // JS 回调在别的线程：一律 post 回主线程再改 Compose 状态
                    addJavascriptInterface(
                        MermaidBridge(
                            post = { block -> post { if (webView === this) block() } },
                            applyHeight = { px, clipped ->
                                if (px > 0) {
                                    if (heightCssPx == 0 && fullScreen) onWebView(this)
                                    heightCssPx = px
                                }
                                onClipped(clipped)
                            },
                            reportError = onFailure,
                            reportReady = {
                                ready = true
                                push(this)
                            },
                        ),
                        BridgeName,
                    )
                    loadUrl(AssetUrl)
                    webView = this
                    if (!fullScreen) onWebView(this)
                }
            },
            update = { view ->
                push(view)
            },
            onReset = null,
            onRelease = { view ->
                webView = null
                onWebView(null)
                releaseJournalWebView(view)
            },
        )

        /*
         * 加载中：图还没画出来时盖一句提示。
         *
         * ⚠️ **刻意是静态文字，没有呼吸/转圈动画。**
         * 动画会让父节点每帧重绘，正好压在 WebView 那一层上，把"渲染线程正在画它"
         * 的窗口撑得更大。
         */
        if (heightCssPx == 0) {
            MermaidLoading(modifier = Modifier.matchParentSize())
        }
    }

    if (preview != null && heightCssPx > 0) {
        val heightPx = with(LocalDensity.current) { heightCssPx.dp.roundToPx() }
        val view = webView
        if (view != null && measured == IntSize(preview.widthPx, heightPx)) {
            LaunchedEffect(view, measured, heightCssPx) {
                repeat(3) { attempt ->
                    val captured = view.captureMermaidPreview(measured, heightCssPx)
                    if (captured != null) {
                        onSnapshot(captured)
                        return@LaunchedEffect
                    }
                    if (attempt < 2) delay(80L)
                }
            }
        }
    }
}

internal fun releaseJournalWebView(view: WebView) {
    view.stopLoading()
    view.removeJavascriptInterface(BridgeName)
    view.webChromeClient = null
    (view.parent as? ViewGroup)?.removeView(view)
    // The previous display list can still reference WebView's renderer on the render thread.
    Handler(Looper.getMainLooper()).postDelayed({ view.destroy() }, WebViewDestroyDelayMs)
}

/** 加载态的一层：与图同区域居中，出图后自然消失（不占额外高度）。 */
@Composable
private fun MermaidLoading(modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.mermaid_loading),
            style = MaterialTheme.typography.labelMedium,
            color = colors.placeholder,
        )
    }
}

/** 真失败时的退路：把源码显示出来，并说清楚**为什么**没画出来。 */
@Composable
private fun MermaidFallback(code: String, reason: String?, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(SoftShape)
            .background(colors.fieldBackground)
            .padding(12.dp),
    ) {
        Text(
            text = stringResource(R.string.mermaid_render_failed),
            style = MaterialTheme.typography.labelMedium,
            color = colors.danger,
        )
        reason?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it.take(200),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        MermaidSource(code)
        CopyDiagramSource(code)
    }
}

@Composable
private fun CopyDiagramSource(code: String) {
    val context = LocalContext.current
    IconCircleButton(AppIcons.Copy, stringResource(R.string.action_copy),
        onClick = { copyToClipboard(context, code) }, size = 38.dp)
}

@Composable
private fun MermaidSource(code: String) {
    SelectionContainer {
        Text(code, modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp),
            softWrap = false, style = CodeTextStyle, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * 一段 ```mermaid 围栏的完整卡片：可切换「图表 / 代码」。
 *
 * 默认显示图表；只有页面真的报错才自动退回源码（见 [MermaidDiagram]）。
 * 保留「代码」这一档是刻意的：用户想把图改一改、或者把它复制到别处时，
 * 源码必须够得着。
 */
@Composable
fun MermaidBlock(
    code: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    var showDiagram by remember(code) { mutableStateOf(true) }
    var failed by remember(code) { mutableStateOf(false) }
    var clipped by remember(code) { mutableStateOf(false) }
    var expanded by remember(code) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(SoftShape)
            .background(colors.fieldBackground),
    ) {
        MermaidHeader(
            showDiagram = showDiagram,
            onToggle = { showDiagram = !showDiagram },
            onExpand = if (failed) null else ({ expanded = true }),
            code = code,
        )
        if (showDiagram) {
            Box(
                Modifier.fillMaxWidth().clickable(
                    enabled = !failed,
                    onClickLabel = stringResource(R.string.mermaid_expand),
                    onClick = { expanded = true },
                ),
            ) {
                MermaidDiagram(
                    code = code,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 10.dp),
                    onState = { error, overflow -> failed = error; clipped = overflow },
                )
                if (clipped && !failed) Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(20.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, colors.fieldBackground))))
            }
            if (clipped && !failed) Text(
                stringResource(R.string.mermaid_preview_hint),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        } else {
            MermaidSource(code)
        }
    }
    if (expanded) MermaidViewer(code = code, onDismiss = { expanded = false })
}

@Composable
private fun MermaidViewer(code: String, onDismiss: () -> Unit) {
    val colors = LocalChatColors.current
    var view by remember { mutableStateOf<WebView?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(colors.pageBackground).navigationBarsPadding()) {
            SettingsTopBar(title = stringResource(R.string.mermaid_label), onBack = onDismiss, action = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WebPreviewImageActions(view, diagram = true)
                }
            })
            MermaidDiagram(
                code,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                fullScreen = true,
                onWebView = { view = it },
            )
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.mermaid_zoom_out),
                    modifier = Modifier.clickable { view?.evaluateJavascript("diagramZoom(0.8)", null) }.padding(12.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    stringResource(R.string.mermaid_fit),
                    modifier = Modifier.clickable { view?.evaluateJavascript("diagramFit()", null) }.padding(12.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    stringResource(R.string.mermaid_zoom_in),
                    modifier = Modifier.clickable { view?.evaluateJavascript("diagramZoom(1.25)", null) }.padding(12.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                stringResource(R.string.mermaid_gestures),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
            )
        }
    }
}

/** 图表 / 代码 两种形态的切换头（对齐官方的「图表 · 代码」）。 */
@Composable
fun MermaidHeader(
    showDiagram: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onExpand: (() -> Unit)? = null,
    code: String? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.mermaid_label),
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(
                if (showDiagram) R.string.mermaid_show_code else R.string.mermaid_show_diagram,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onToggle)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        if (code != null) CopyDiagramSource(code)
        if (showDiagram && onExpand != null) {
            Text(
                stringResource(R.string.mermaid_expand),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onExpand).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * JS ↔ Kotlin 的桥。
 *
 * 只暴露四个**只接收字符串 / 整数**的回调 —— 页面里跑的是模型产出的图表代码，
 * 桥暴露得越少，被利用的面越小。[post] 把它切回主线程再改状态。
 *
 * ⚠️ 属性名与方法名**必须不同**：同名时方法体里的 `onHeight(...)` 解析到的是
 * 方法自己，编译器只会报一句"类型检查出现递归问题"，很难看出是自调用。
 */
private class MermaidBridge(
    private val post: (() -> Unit) -> Unit,
    private val applyHeight: (Int, Boolean) -> Unit,
    private val reportError: (String) -> Unit,
    private val reportReady: () -> Unit,
) {
    @JavascriptInterface
    fun onHeight(px: Int, clipped: Boolean) = post { applyHeight(px, clipped) }

    @JavascriptInterface
    fun onError(message: String) = post { reportError(message) }

    @JavascriptInterface
    fun onReady() = post { reportReady() }

    @JavascriptInterface
    fun onLog(message: String) = Log.d(MermaidLogTag, message)
}

private const val MermaidLogTag = "Mermaid"

private const val BridgeName = "Bridge"

private const val AssetHost = "appassets.androidplatform.net"
private const val AssetUrl = "https://$AssetHost/view.html"
private val DiagramModule = Regex("""/chunks/mermaid\.esm\.min/[A-Za-z0-9_-]+\.mjs""")

/** 还没有高度时的占位高度：别让首屏只有一厘米，出图那一刻整段跳动。 */
private val LoadingHeight = 120.dp

/**
 * 销毁 WebView 前等多久（毫秒）。
 *
 * 只求"这一帧的显示列表已经画完"，不是精确值；800ms 足够跨过几次 vsync，
 * 又短到不会让一屏图的 WebView 同时压在内存里。
 */
private const val WebViewDestroyDelayMs = 800L

/**
 * 组合之后等多久才真正建 WebView（毫秒）。
 *
 * LazyColumn 打开会话时会先组合一批、随即丢弃视口外那几条；等这一拍过去还活着，
 * 才值得为它起一个 WebView 并加载图表模块。
 */
private const val WebViewCreateDelayMs = 160L

/** 感知亮度，用来决定 mermaid 用亮色还是深色主题。 */
private fun Color.luminance(): Float = 0.299f * red + 0.587f * green + 0.114f * blue
