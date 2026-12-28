package com.bombless.bandroid

import android.graphics.Bitmap
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.viewinterop.AndroidView

sealed interface RemoteFrame {
    val width: Int
    val height: Int

    class Jpeg(val bitmap: Bitmap) : RemoteFrame {
        override val width get() = bitmap.width
        override val height get() = bitmap.height
    }

    class Html(override val width: Int, override val height: Int, css: String, html: String) : RemoteFrame {
        val encoded = Base64.encodeToString("""<!doctype html><meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'">
            <meta name="viewport" content="width=$width,user-scalable=no">
            <style>html{-webkit-text-size-adjust:none}$css</style><body>$html</body>""".toByteArray(), Base64.NO_WRAP)
    }
}

@Composable
fun RemotePage(frame: RemoteFrame) {
    val size = Modifier.aspectRatio(frame.width.toFloat() / frame.height)
    when (frame) {
        is RemoteFrame.Jpeg -> Image(frame.bitmap.asImageBitmap(), "远程页面", modifier = size)
        is RemoteFrame.Html -> AndroidView(
            modifier = size,
            factory = { context ->
                WebView(context).apply {
                    settings.apply {
                        javaScriptEnabled = false
                        allowContentAccess = false
                        allowFileAccess = false
                        blockNetworkLoads = true
                        domStorageEnabled = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        setSupportZoom(false)
                        textZoom = 100
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                        override fun onPageFinished(view: WebView, url: String) = view.clearHistory()
                    }
                    isHorizontalScrollBarEnabled = false
                    isVerticalScrollBarEnabled = false
                    isFocusable = false
                    importantForAutofill = WebView.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                }
            },
            onRelease = { it.destroy() },
            update = { view ->
                if (view.tag !== frame) {
                    view.tag = frame
                    view.loadData(frame.encoded, "text/html", "base64")
                }
            }
        )
    }
}
