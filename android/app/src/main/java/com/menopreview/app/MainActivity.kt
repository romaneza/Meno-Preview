package com.menopreview.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.menopreview.core.Json
import java.io.File
import java.io.FileInputStream

/** Hosts the preview UI (HTML/JS in assets/ui, shared design with the desktop app) in a WebView. */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private var lastStorageGranted = false
    private val listener: (String, String) -> Unit = { event, json ->
        web.post {
            web.evaluateJavascript("window.__mpEmit && window.__mpEmit(${Json.quote(event)}, $json)", null)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        window.statusBarColor = Color.parseColor("#18191c")
        window.navigationBarColor = Color.parseColor("#18191c")
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#111214"))
        setContentView(web)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = false
            setSupportZoom(false)
            mediaPlaybackRequiresUserGesture = true
        }
        web.addJavascriptInterface(Bridge(), "MPAndroid")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                serve(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.host != HOST
        }
        Engine.addListener(listener)
        applyKeepScreenOn()
        lastStorageGranted = Engine.storageGranted()
        web.loadUrl("https://$HOST/index.html")
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        val granted = Engine.storageGranted()
        if (granted != lastStorageGranted) {
            lastStorageGranted = granted
            if (granted) Engine.sink.log("ok", "Izin akses file diberikan. Foto akan disimpan di Pictures/MenoPreview.")
            if (Engine.running) {
                // Switch the server to the new save folder.
                Thread {
                    try { Engine.startServer() } catch (e: Exception) { Engine.sink.log("error", e.message ?: "Gagal") }
                    Engine.sink.emit("refresh", emptyMap())
                }.start()
            }
        }
        listener("refresh", "{}")
    }

    override fun onDestroy() {
        Engine.removeListener(listener)
        web.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.__mpBack ? window.__mpBack() : false") { handled ->
            if (handled != "true") moveTaskToBack(true) // keep running in the background
        }
    }

    private fun applyKeepScreenOn() {
        if (Engine.settings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun serve(url: Uri): WebResourceResponse? {
        if (url.host != HOST) return null
        val path = url.path ?: "/"
        return try {
            if (path == "/file") {
                val f = File(url.getQueryParameter("p") ?: return notFound()).canonicalFile
                val ok = Engine.allowedRoots().any { r -> f.path.startsWith(r.canonicalPath + File.separator) }
                if (!ok || !f.isFile) return notFound()
                WebResourceResponse("image/jpeg", null, FileInputStream(f)).apply {
                    responseHeaders = mapOf("Cache-Control" to "max-age=86400")
                }
            } else {
                val name = path.trimStart('/').ifEmpty { "index.html" }
                if (name.contains("..")) return notFound()
                val mime = when (name.substringAfterLast('.')) {
                    "html" -> "text/html"
                    "js" -> "application/javascript"
                    "css" -> "text/css"
                    "png" -> "image/png"
                    "svg" -> "image/svg+xml"
                    else -> "application/octet-stream"
                }
                WebResourceResponse(mime, "utf-8", assets.open("ui/$name")).apply {
                    responseHeaders = mapOf("Cache-Control" to "no-cache")
                }
            }
        } catch (e: Exception) {
            notFound()
        }
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), "".byteInputStream())

    private fun startSafely(i: Intent): Boolean = try {
        startActivity(i)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    /** Called from JavaScript: `MPAndroid.invoke(cmd, argsJson)` returns `{ok, value | error}` as JSON. */
    inner class Bridge {
        @JavascriptInterface
        fun invoke(cmd: String, argsJson: String?): String {
            return try {
                val args = (argsJson?.takeIf { it.isNotBlank() }?.let { Json.decode(it) } as? Map<*, *>) ?: emptyMap<String, Any?>()
                Json.encode(mapOf("ok" to true, "value" to run(cmd, args)))
            } catch (e: Throwable) {
                Json.encode(mapOf("ok" to false, "error" to (e.message ?: e.javaClass.simpleName)))
            }
        }

        private fun run(cmd: String, args: Map<*, *>): Any? = when (cmd) {
            "get_settings" -> Engine.settings.toMap()
            "save_settings" -> {
                val s = AppSettings.fromMap(args["settings"] as? Map<*, *> ?: emptyMap<String, Any?>())
                Engine.saveSettings(s)
                runOnUiThread { applyKeepScreenOn() }
                null
            }
            "status" -> Engine.status()
            "start_server" -> Engine.startServer()
            "stop_server" -> { Engine.stopServer(); null }
            "list_photos" -> Engine.photos()
            "recent_logs" -> Engine.recentLogs()
            "grant_storage" -> {
                val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                if (!startSafely(i)) startSafely(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                null
            }
            "battery_unrestricted" -> {
                @SuppressLint("BatteryLife")
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                if (!startSafely(i)) startSafely(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                null
            }
            "notification_settings" -> {
                startSafely(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                null
            }
            "open_photo" -> {
                val path = args["path"] as? String ?: throw IllegalArgumentException("path kosong")
                val open = { uri: Uri? ->
                    if (uri == null) Engine.sink.log("warn", "Foto belum ada di Galeri (beri izin akses file agar disimpan di Pictures).")
                    else runOnUiThread {
                        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (!startSafely(i)) Engine.sink.log("warn", "Tidak ada aplikasi Galeri untuk membuka foto.")
                    }
                }
                val known = Engine.galleryUri(path)
                if (known != null) open(known)
                else if (Engine.storageGranted()) Engine.scanForGallery(path, open)
                else open(null)
                null
            }
            else -> throw IllegalArgumentException("Perintah tidak dikenal: $cmd")
        }
    }

    companion object {
        const val HOST = "mp.local"
    }
}
