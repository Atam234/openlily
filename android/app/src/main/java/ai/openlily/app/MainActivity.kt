package ai.openlily.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * A thin native shell around a WebView voice client.
 *
 * The UI and WebRTC live in `assets/index.html` (the WebView's built-in WebRTC
 * stack talks to the openlily server's SmallWebRTC transport). This activity only:
 *  - serves the page from a secure origin (needed for getUserMedia),
 *  - grants the microphone to the page once Android's RECORD_AUDIO is allowed,
 *  - proxies the `/api/offer` signalling HTTP calls natively, so a plain-HTTP
 *    LAN server works without CORS / mixed-content trouble,
 *  - switches the phone into voice-call audio mode (echo cancellation, speaker).
 */
class MainActivity : Activity() {

    private lateinit var webView: WebView
    private val io = Executors.newCachedThreadPool()
    private var pendingPermission: PermissionRequest? = null

    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            setBackgroundColor(0xFF0F1115.toInt())
            addJavascriptInterface(Bridge(), "OpenlilyNative")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread { handlePermission(request) }
                }
            }
        }
        setContentView(webView)
        webView.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    private fun handlePermission(request: PermissionRequest) {
        val wantsMic = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
        if (!wantsMic) {
            request.deny()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
        } else {
            pendingPermission = request
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        val req = pendingPermission ?: return
        pendingPermission = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
        } else {
            req.deny()
        }
    }

    private fun setCallAudio(active: Boolean) {
        if (active) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            volumeControlStream = AudioManager.STREAM_VOICE_CALL
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            routeToSpeaker(true)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            routeToSpeaker(false)
            audioManager.mode = AudioManager.MODE_NORMAL
            volumeControlStream = AudioManager.USE_DEFAULT_STREAM_TYPE
        }
    }

    @Suppress("DEPRECATION")
    private fun routeToSpeaker(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (on) {
                // Prefer a headset / Bluetooth device if one is connected, else the loudspeaker.
                val devices = audioManager.availableCommunicationDevices
                val preferred = devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                preferred?.let { audioManager.setCommunicationDevice(it) }
            } else {
                audioManager.clearCommunicationDevice()
            }
        } else {
            audioManager.isSpeakerphoneOn = on
        }
    }

    override fun onDestroy() {
        setCallAudio(false)
        webView.destroy()
        io.shutdownNow()
        super.onDestroy()
    }

    /** Methods callable from the page as `window.OpenlilyNative.*`. */
    inner class Bridge {
        private val prefs = getSharedPreferences("openlily", Context.MODE_PRIVATE)

        @JavascriptInterface
        fun getServerUrl(): String = prefs.getString("server_url", "") ?: ""

        @JavascriptInterface
        fun setServerUrl(url: String) {
            prefs.edit().putString("server_url", url).apply()
        }

        @JavascriptInterface
        fun setCallActive(active: Boolean) {
            runOnUiThread { setCallAudio(active) }
        }

        /**
         * Make an HTTP request off the UI thread; the result is delivered to
         * `window.__openlilyNativeResponse(id, status, body)` (status 0 = network error).
         */
        @JavascriptInterface
        fun request(id: String, method: String, url: String, body: String) {
            io.execute {
                var status = 0
                var text: String
                try {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 60_000
                    conn.requestMethod = method
                    conn.setRequestProperty("Content-Type", "application/json")
                    if (body.isNotEmpty()) {
                        conn.doOutput = true
                        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                    status = conn.responseCode
                    val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                    text = stream?.bufferedReader()?.use { it.readText() } ?: ""
                    conn.disconnect()
                } catch (e: Exception) {
                    text = e.message ?: e.javaClass.simpleName
                }
                val js = "window.__openlilyNativeResponse(" +
                    JSONObject.quote(id) + "," + status + "," + JSONObject.quote(text) + ")"
                runOnUiThread { webView.evaluateJavascript(js, null) }
            }
        }
    }

    companion object {
        private const val REQ_MIC = 1001
    }
}
