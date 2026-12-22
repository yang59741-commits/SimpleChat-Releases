package com.simplechat.app.ui.markdown

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

// 首次可见的图表或画板才启动引擎。多个卡片共用启动结果，不保留 Activity、正文或 WebView。
private var started = false
private var ready by mutableStateOf(false)

@Composable
internal fun rememberWebViewReady(): Boolean {
    if (ready) return true
    val app = LocalContext.current.applicationContext
    // LaunchedEffect 与 WebKit 的回调都在主线程，滚走第一个卡片不会取消其他卡片的准备。
    LaunchedEffect(app) {
        if (started) return@LaunchedEffect
        started = true
        val config = WebViewStartUpConfig.Builder(Dispatchers.Default.asExecutor()).build()
        WebViewCompat.startUpWebView(
            app, config,
            object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                override fun onResult(result: WebViewStartUpResult) { ready = true }

                override fun onError(error: WebViewStartupException) {
                    Log.w("SimpleChat", "Async WebView startup failed, using normal view initialization", error)
                    ready = true
                }
            },
        )
    }
    return false
}
