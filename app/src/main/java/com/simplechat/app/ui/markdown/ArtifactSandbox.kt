package com.simplechat.app.ui.markdown

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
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
import androidx.compose.runtime.DisposableEffect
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
import com.simplechat.app.ui.common.crayonBorder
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
    fun wrapDocument(rawSource: String, language: String, dark: Boolean): String {
        val bgHex = if (dark) "#1E1D1B" else "#FBF8F1"
        val fgHex = if (dark) "#EAE4D7" else "#2B2620"
        val borderHex = if (dark) "#3A3631" else "#E2D9C8"
        val isSvg = language.trim().equals("svg", ignoreCase = true)
        val cspMeta = """<meta http-equiv="Content-Security-Policy" content="$STRICT_CSP">"""
        val viewportMeta = """<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes">"""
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
                  $viewportMeta
                  $cspMeta
                  $baseStyle
                </head>
                <body>
                  <div class="svg-stage">$rawSource</div>
                </body>
                </html>
            """.trimIndent()
        }

        val trimmed = rawSource.trim()
        val hasDocShell = DOC_SHELL_REGEX.containsMatchIn(trimmed)
        if (!hasDocShell) {
            return """
                <!DOCTYPE html>
                <html>
                <head>
                  <meta charset="utf-8">
                  $viewportMeta
                  $cspMeta
                  $baseStyle
                </head>
                <body>
                  $trimmed
                </body>
                </html>
            """.trimIndent()
        }

        val headMatch = HEAD_OPEN_REGEX.find(trimmed)
        if (headMatch != null) {
            val insertAt = headMatch.range.last + 1
            return buildString {
                append(trimmed, 0, insertAt)
                append('\n').append(cspMeta).append('\n').append(viewportMeta)
                append(trimmed, insertAt, trimmed.length)
            }
        }
        val htmlMatch = HTML_OPEN_REGEX.find(trimmed)
        if (htmlMatch != null) {
            val insertAt = htmlMatch.range.last + 1
            return buildString {
                append(trimmed, 0, insertAt)
                append("\n<head><meta charset=\"utf-8\">").append(viewportMeta).append(cspMeta).append("</head>")
                append(trimmed, insertAt, trimmed.length)
            }
        }
        return "$cspMeta\n$trimmed"
    }

    /** 允许离线页面内联资源，阻断一切外部网络或本地协议请求。 */
    fun isAllowedSandboxUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.trim().lowercase()
        return lower == "about:blank" || lower.startsWith("data:") || lower.startsWith("blob:")
    }

    private val DOC_SHELL_REGEX = Regex("""<!doctype\s+html|<html\b""", RegexOption.IGNORE_CASE)
    private val HEAD_OPEN_REGEX = Regex("""<head\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val HTML_OPEN_REGEX = Regex("""<html\b[^>]*>""", RegexOption.IGNORE_CASE)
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
    val pageBackground = MaterialTheme.colorScheme.background
    var showSource by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableIntStateOf(0) }
    val document = remember(source, language, dark) {
        ArtifactSandbox.wrapDocument(source, language, dark)
    }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { view ->
                runCatching {
                    view.stopLoading()
                    view.loadUrl("about:blank")
                    view.clearHistory()
                    view.destroy()
                }
            }
            webViewRef = null
        }
    }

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
                        .crayonBorder(PillShape, seed = 11, wobble = 0.35f)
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

            // ── 画板内容区 ──
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(SketchShapes.Card)
                    .background(colors.card)
                    .crayonBorder(SketchShapes.Card, seed = 17, wobble = 0.4f),
            ) {
                if (showSource) {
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
                } else {
                    val bgArgb = colors.card.toArgb()
                    AndroidView(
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
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean = true

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        val url = request?.url?.toString()
                                        if (ArtifactSandbox.isAllowedSandboxUrl(url)) return null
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
                        update = { view ->
                            view.setBackgroundColor(if (dark) AndroidColor.parseColor("#1E1D1B") else AndroidColor.parseColor("#FBF8F1"))
                            val key = document to reloadTick
                            if (view.tag != key) {
                                view.tag = key
                                view.loadDataWithBaseURL("about:blank", document, "text/html", "UTF-8", null)
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}
