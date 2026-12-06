package com.qingyin.a306player.kugou

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Runs the packaged Dart client on demand. No WebView is attached to the UI. */
internal object KugouDart {
    private const val ORIGIN = "https://musik.invalid"
    private val http = OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS).build()
    private val routes = mapOf(
        "login-user.kugou.com" to setOf("/v2/qrcode", "/v2/get_userinfo_qrcode", "/v7/send_mobile_code"),
        "loginserviceretry.kugou.com" to setOf("/v7/login_by_verifycode"),
        "gateway.kugou.com" to setOf("/v7/get_all_list", "/pubsongs/v2/get_other_list_file_nofilt", "/v5/url")
    )

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun request(context: Context, operation: String, params: JSONObject = JSONObject(),
                        client: OkHttpClient = http, progress: (JSONObject) -> Unit = {}): JSONObject = withContext(Dispatchers.Main.immediate) {
        val args = JSONObject(params.toString()).put("operation", operation)
        val result = CompletableDeferred<JSONObject>()
        val bridge = Session(args, result, client, progress)
        val view = WebView(context.applicationContext)
        try {
            view.settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
                cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
            }
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    return when (request.url.toString()) {
                        "$ORIGIN/" -> {
                            val html = """<!doctype html><meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'"><script defer src="/client.js"></script>"""
                            WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
                        }
                        "$ORIGIN/client.js" -> WebResourceResponse("application/javascript", "UTF-8",
                            context.assets.open("kugou/client.js"))
                        else -> WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), null)
                    }
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    result.completeExceptionally(IOException("酷狗客户端已中断"))
                    return true
                }
            }
            view.addJavascriptInterface(bridge, "Musik")
            view.loadUrl("$ORIGIN/")
            withTimeoutOrNull(if (operation == "login") 180_000L else 35_000L) { result.await() }
                ?: throw IOException("酷狗请求超时，请重试")
        } finally {
            bridge.close()
            result.cancel()
            view.removeJavascriptInterface("Musik")
            view.destroy()
        }
    }

    private class Session(
        private val args: JSONObject,
        private val result: CompletableDeferred<JSONObject>,
        private val client: OkHttpClient,
        private val progress: (JSONObject) -> Unit
    ) {
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var closed = false
        @Volatile private var active: Call? = null

        fun close() {
            closed = true
            active?.cancel()
        }

        @JavascriptInterface fun arguments(): String = if (closed) "{}" else args.toString()

        // WebView dispatches this interface on its own bridge thread, separate from Compose.
        @JavascriptInterface fun exchange(input: String): String {
            return try {
                val data = JSONObject(input)
                val url = data.getString("url").toHttpUrl()
                require(url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty()
                    && routes[url.host]?.contains(url.encodedPath) == true)
                val headers = data.getJSONObject("headers")
                val builder = Request.Builder().url(url)
                for (name in headers.keys()) builder.header(name, headers.getString(name))
                when (data.getString("method")) {
                    "GET" -> builder.get()
                    "POST" -> builder.post(Base64.decode(data.getString("body"), Base64.DEFAULT)
                        .toRequestBody(headers.optString("content-type", "application/json").toMediaTypeOrNull()))
                    else -> throw IOException()
                }
                val call = client.newCall(builder.build())
                active = call
                if (closed) { call.cancel(); throw IOException() }
                call.execute().use { response ->
                    val source = response.body?.source() ?: throw IOException()
                    if (source.request(2_000_001)) throw IOException()
                    val cookies = JSONObject()
                    response.header("Set-Cookie")?.let { cookies.put("set-cookie", it) }
                    JSONObject().put("code", response.code).put("headers", cookies)
                        .put("body", Base64.encodeToString(source.readByteArray(), Base64.NO_WRAP)).toString()
                }
            } catch (_: Exception) { "{}" }
            finally { active = null }
        }

        @JavascriptInterface fun event(message: String) {
            main.post {
                if (closed || !result.isActive) return@post
                try {
                    val event = JSONObject(message)
                    val data = event.getJSONObject("data")
                    when (event.getString("type")) {
                        "done" -> result.complete(data)
                        "progress" -> progress(data)
                        else -> result.completeExceptionally(IOException("酷狗未能完成请求"))
                    }
                } catch (e: Exception) { result.completeExceptionally(e) }
            }
        }
    }
}
