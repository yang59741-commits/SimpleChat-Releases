package com.simplechat.app.ui.markdown

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.webkit.ConsoleMessage
import android.webkit.JsResult
import android.webkit.WebChromeClient
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.ui.chat.copyToClipboard
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.CodeTextStyle
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.ByteArrayInputStream

/**
 * 「手账画板」HTML / SVG 离线沙盒预览。
 *
 * 与 [MermaidDiagram] 共用同一套离线安全基线：
 * - 软件渲染层（`LAYER_TYPE_SOFTWARE`）避免 Android `GLFunctorDrawable` 析构期 SIGSEGV；
 * - 零外网访问（`blockNetworkLoads = true` + 严格 CSP + `shouldInterceptRequest` 拦截全部外部请求）；
 * - 禁止本地文件/ContentProvider 探测（`allowFileAccess = false`、`allowContentAccess = false`）；
 * - 禁止页面跳转（`shouldOverrideUrlLoading = true`）；
 * - 仅在用户主动点击代码块顶栏「预览画板」时才拉起 WebView，聊天列表滑动零开销。
 */
internal object ArtifactSandbox {

    private val PREVIEWABLE_LANGS = setOf("html", "htm", "svg")

    const val STRICT_CSP =
        "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data: blob:; font-src data:;"

    fun isPreviewableLanguage(language: String?): Boolean =
        language?.trim()?.lowercase() in PREVIEWABLE_LANGS

    /** 构造注入了严格 CSP 与纸张日夜底色的离线沙盒 HTML 文档（纯函数，有单测）。 */
    fun wrapDocument(
        rawSource: String,
        language: String,
        dark: Boolean,
        bgHex: String = if (dark) "#1E1D1B" else "#FBF8F1",
        fgHex: String = if (dark) "#EAE4D7" else "#2B2620",
    ): String {
        val borderHex = if (dark) "#3A3631" else "#E2D9C8"
        val isSvg = language.trim().equals("svg", ignoreCase = true)
        val cspMeta = """<meta http-equiv="Content-Security-Policy" content="$STRICT_CSP">"""
        val viewportMeta = """<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes">"""
        val scheme = if (dark) "dark" else "light"
        val fallback = "<style>:where(:root){color-scheme:$scheme}:where(html,body){background:$bgHex;color:$fgHex}</style>"
        val diagnostics = """
            <script>
            window.addEventListener('error',function(e){if(e.message)console.warn('artboard-error:'+String(e.message).slice(0,180))});
            window.addEventListener('unhandledrejection',function(e){console.warn('artboard-error:'+String(e.reason && e.reason.message || e.reason).slice(0,180))});
            document.addEventListener('securitypolicyviolation',function(e){try{var host=new URL(e.blockedURI).hostname;if(host)console.warn('artboard-host:'+host)}catch(_){}});
            </script>
        """.trimIndent()
        val head = "$cspMeta\n$viewportMeta\n$fallback\n$diagnostics"
        val baseStyle = """
            <style>
              :root { color-scheme: ${if (dark) "dark" else "light"}; }
              html, body {
                margin: 0;
                padding: ${if (isSvg) "16px" else "12px"};
                background: $bgHex;
                color: $fgHex;
                font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Noto Sans CJK SC", sans-serif;
                box-sizing: border-box;
                overflow-x: auto;
              }
              *, *::before, *::after { box-sizing: inherit; }
              .svg-stage {
                min-height: calc(100vh - 32px);
                display: flex;
                align-items: center;
                justify-content: center;
              }
              .svg-stage > svg {
                max-width: 100%;
                height: auto;
                display: block;
                border-radius: 12px;
                border: 1px solid $borderHex;
              }
            </style>
        """.trimIndent()

        if (isSvg) {
            return """
                <!DOCTYPE html>
                <html>
                <head>
                  <meta charset="utf-8">
                  $head
                  $baseStyle
                </head>
                <body>
                  <div class="svg-stage">$rawSource</div>
                </body>
                </html>
            """.trimIndent()
        }

        val trimmed = rawSource.trim()
        val prefix = documentPrefix(trimmed)
        if (prefix == null) {
            return """
                <!DOCTYPE html>
                <html>
                <head>
                  <meta charset="utf-8">
                  $head
                  $baseStyle
                </head>
                <body>
                  $trimmed
                </body>
                </html>
            """.trimIndent()
        }

        val (offset, hasHead) = prefix
        val injection = if (hasHead) "\n$head" else """<head><meta charset="utf-8">$head</head>"""
        return trimmed.substring(0, offset) + injection + trimmed.substring(offset)
    }

    // 只接受开头的文档声明、普通注释与结构标签，永不在正文、脚本或属性中搜索。
    // 无法确定安全插入点时，在受信任的文档外壳里把整个输入作为片段处理。
    private fun documentPrefix(html: String): Pair<Int, Boolean>? {
        var pos = 0
        fun skipTrivia() {
            while (true) {
                while (pos < html.length && html[pos] in " \t\r\n\u000c") pos++
                if (!html.startsWith("<!--", pos)) break
                val end = html.indexOf("--", pos + 4)
                if (end < 0 || !html.startsWith("-->", end) ||
                    html.startsWith(">", pos + 4) || html.startsWith("->", pos + 4)) break
                pos = end + 3
            }
        }
        fun consume(pattern: Regex): Boolean {
            val tag = pattern.matchAt(html, pos) ?: return false
            pos = tag.range.last + 1
            return true
        }
        skipTrivia()
        val doctype = consume(DOCTYPE)
        skipTrivia()
        val root = consume(HTML_OPEN)
        skipTrivia()
        val hasHead = consume(HEAD_OPEN)
        return if (doctype || root || hasHead) pos to hasHead else null
    }

    /** 允许离线页面内联资源，阻断一切外部网络或本地协议请求。 */
    fun isAllowedSandboxUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.trim().lowercase()
        return lower == "about:blank" || lower.startsWith("data:") || lower.startsWith("blob:")
    }

    private val DOCTYPE = Regex("""<!doctype\s+html\s*>""", RegexOption.IGNORE_CASE)
    private const val ATTRIBUTES = """(?:\s++[a-zA-Z_:][\w:.-]*+(?:\s*=\s*(?:"[^"]*+"|'[^']*+'|[^\s"'=<>`]++))?)*+\s*>"""
    private val HTML_OPEN = Regex("<html$ATTRIBUTES", RegexOption.IGNORE_CASE)
    private val HEAD_OPEN = Regex("<head$ATTRIBUTES", RegexOption.IGNORE_CASE)
}

/** 代码块标题栏里的「预览画板」小胶囊。 */
@Composable
internal fun ArtifactPreviewChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .clip(PillShape)
            .background(colors.capsuleSelected)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Icon(
            imageVector = AppIcons.Monitor,
            contentDescription = null,
            tint = colors.sayText,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = stringResource(R.string.artifact_preview_button),
            style = MaterialTheme.typography.labelSmall,
            color = colors.sayText,
            maxLines = 1,
        )
    }
}

/** 全屏离线「手账画板」交互预览窗。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ArtifactSandboxDialog(
    source: String,
    language: String,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val context = LocalContext.current
    val pageBackground = colors.card
    val ink = MaterialTheme.colorScheme.onSurface
    var showSource by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableIntStateOf(0) }
    val document = remember(source, language, dark, pageBackground, ink) {
        ArtifactSandbox.wrapDocument(source, language, dark, pageBackground.cssHex(), ink.cssHex())
    }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }

    var notice by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(document, reloadTick) { notice = null }
    var pageDialog by remember { mutableStateOf<AlertDialog?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(pageBackground)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // ── 顶栏：画板标题 + 离线沙盒标记 + 源码/重载/关闭 ──
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.artifact_sandbox_title, language.uppercase()),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.artifact_sandbox_offline_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }

                // 预览 / 源码切换
                Box(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(colors.fieldBackground)
                        .crayonBorder(PillShape, color = colors.softLine, width = SoftLineWidth, seed = 11, wobble = 0.35f)
                        .clickable { showSource = !showSource }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (showSource) R.string.artifact_tab_preview else R.string.artifact_tab_source,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                if (!showSource) {
                    IconCircleButton(
                        icon = AppIcons.Refresh,
                        contentDescription = stringResource(R.string.artifact_reload),
                        onClick = { reloadTick++ },
                        size = 34.dp,
                        iconSize = 17.dp,
                        tint = colors.processText,
                    )
                }

                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                    size = 34.dp,
                    iconSize = 17.dp,
                    tint = colors.processText,
                )
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showSource) {
                    IconCircleButton(AppIcons.Copy, stringResource(R.string.action_copy),
                        onClick = { copyToClipboard(context, source) }, size = 42.dp)
                } else {
                    WebPreviewImageActions(webViewRef.takeUnless { loading }, diagram = false)
                }
                ExportArtboardDocument(document)
            }
            notice?.let { message ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    IconCircleButton(AppIcons.Close, stringResource(R.string.action_close), onClick = { notice = null }, size = 38.dp)
                }
            }
            // ── 画板内容区 ──
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(SketchShapes.Card)
                    .background(colors.card)
                    .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth, seed = 17, wobble = 0.4f),
            ) {
                val bgArgb = colors.card.toArgb()
                if (rememberWebViewReady()) AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewRef = this
                            // 与 MermaidDiagram 同一规避：避免硬件 GLFunctor 析构崩溃
                            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                            setBackgroundColor(bgArgb)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = false
                                databaseEnabled = false
                                allowFileAccess = false
                                allowContentAccess = false
                                blockNetworkLoads = true
                                blockNetworkImage = true
                                cacheMode = WebSettings.LOAD_NO_CACHE
                                builtInZoomControls = true
                                displayZoomControls = false
                                useWideViewPort = true
                                loadWithOverviewMode = true
                            }
                            fun blocked(request: WebResourceRequest?) {
                                val host = request?.url?.host?.take(120) ?: return
                                post { if (webViewRef === this) notice = ctx.getString(R.string.artboard_external_blocked, host) }
                            }
                            fun prompt(message: String?, result: JsResult, confirm: Boolean): Boolean {
                                if (visibility != View.VISIBLE || !isAttachedToWindow) {
                                    result.cancel()
                                    return true
                                }
                                pageDialog?.dismiss()
                                var settled = false
                                val dialog = AlertDialog.Builder(ctx).setTitle(R.string.artboard_page_message)
                                    .setMessage(message.orEmpty().take(500))
                                    .setPositiveButton(android.R.string.ok) { _, _ -> settled = true; result.confirm() }
                                if (confirm) dialog.setNegativeButton(android.R.string.cancel) { _, _ -> settled = true; result.cancel() }
                                pageDialog = dialog.setOnDismissListener { if (!settled) result.cancel() }.show()
                                return true
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult) =
                                    prompt(message, result, false)
                                override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult) =
                                    prompt(message, result, true)
                                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                    val text = message.message()
                                    when {
                                        text.startsWith("artboard-host:") -> notice = ctx.getString(R.string.artboard_external_blocked, text.substringAfter(':').take(120))
                                        text.startsWith("artboard-error:") -> notice = ctx.getString(R.string.artboard_script_error, text.substringAfter(':').take(180))
                                    }
                                    return true
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String?) {
                                    if (view === webViewRef) loading = false
                                }


                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean { blocked(request); return true }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? {
                                    val url = request?.url?.toString()
                                    if (ArtifactSandbox.isAllowedSandboxUrl(url)) return null
                                    blocked(request)
                                    return WebResourceResponse(
                                        "text/plain",
                                        "utf-8",
                                        403,
                                        "Blocked by offline sandbox",
                                        emptyMap(),
                                        ByteArrayInputStream(ByteArray(0)),
                                    )
                                }
                            }
                            tag = document to reloadTick
                            loadDataWithBaseURL("about:blank", document, "text/html", "UTF-8", null)
                        }
                    },
                    onReset = null,
                    onRelease = { view ->
                        pageDialog?.dismiss()
                        pageDialog = null
                        webViewRef = null
                        releaseJournalWebView(view)
                    },
                    update = { view ->
                        view.setBackgroundColor(bgArgb)
                        view.visibility = if (showSource) View.INVISIBLE else View.VISIBLE
                        val key = document to reloadTick
                        if (view.tag != key) {
                            loading = true
                            view.tag = key
                            view.loadDataWithBaseURL("about:blank", document, "text/html", "UTF-8", null)
                        }
                    },
                )
                if (loading && !showSource) {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.align(Alignment.Center))
                }
                if (showSource) {
                    SelectionContainer {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState())
                                .padding(14.dp),
                        ) {
                            Text(
                                text = source,
                                style = CodeTextStyle,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}
