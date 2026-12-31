package com.kimia.apkinstaller

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.JsPromptResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.webkit.WebViewAssetLoader
import com.kimia.apkinstaller.bridge.BridgeRouter
import com.kimia.apkinstaller.bridge.KimiaBridge
import com.kimia.apkinstaller.core.JArr
import com.kimia.apkinstaller.core.JobNotifier
import com.kimia.apkinstaller.core.jObj
import com.kimia.apkinstaller.core.jStr
import java.util.UUID

/**
 * Single-activity host: a hardened WebView serving the bundled web UI from
 * `https://appassets.androidplatform.net/assets/web/index.html` via
 * [WebViewAssetLoader], with the token-guarded native bridge attached.
 *
 * The activity also owns the platform dialogs the WebView cannot do itself:
 * file picker (import APKs), directory picker (SAF repository), runtime
 * permission requests, and VIEW/SEND intent intake (file associations).
 */
class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var router: BridgeRouter
    private var bridge: KimiaBridge? = null
    private val bridgeToken: String = UUID.randomUUID().toString()

    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingOpenPage: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = KimiaApp.require()
        pendingOpenPage = intent?.getStringExtra(JobNotifier.EXTRA_OPEN_PAGE)

        router = BridgeRouter(this, app)
        router.activityProvider = { this }

        webView = WebView(this)
        setContentView(webView)
        configureWebView(app)

        // Wire native -> JS events into the bridge.
        app.eventSink = { name, data ->
            bridge?.emitEvent(name, data)
        }

        webView.loadUrl(HOME_URL)
        handleImportIntent(intent)
    }

    private fun configureWebView(app: KimiaApp) {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setSupportMultipleWindows(false)
        settings.mediaPlaybackRequiresUserGesture = true
        settings.userAgentString = settings.userAgentString + " KIMIA-App/1.0"
        settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                // Only our own bundled origin is allowed inside the WebView.
                return if (url.host == ASSET_HOST) {
                    false
                } else {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, url))
                    } catch (_: Exception) { }
                    true
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                injectBootstrap()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                return launchFilePickerInternal()
            }

            override fun onJsPrompt(
                view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult?
            ): Boolean {
                // Never used by the app; reject to avoid prompt-based abuse.
                result?.cancel()
                return true
            }
        }

        val kimiaBridge = KimiaBridge(router, bridgeToken) { script ->
            webView.post {
                webView.evaluateJavascript(script) { }
            }
        }
        bridge = kimiaBridge
        webView.addJavascriptInterface(kimiaBridge, BRIDGE_NAME)
    }

    /** Injects the per-launch token + optional deep-link page before JS boot logic runs. */
    private fun injectBootstrap() {
        val openPage = pendingOpenPage
        val script = buildString {
            append("window.__KIMIA_TOKEN__ = '").append(bridgeToken).append("';")
            if (openPage != null) {
                append("window.__KIMIA_OPEN_PAGE__ = '").append(openPage.replace("'", "")).append("';")
                pendingOpenPage = null
            }
        }
        webView.evaluateJavascript(script) { }
    }

    // ------------------------------------------------------------------
    // Pickers (called from BridgeRouter and WebChromeClient)
    // ------------------------------------------------------------------

    fun launchFilePicker(): Boolean = launchFilePickerInternal()

    private fun launchFilePickerInternal(): Boolean {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "application/vnd.android.package-archive",
                "application/xapk-package-archive",
                "application/apkm-package-archive",
                "application/zip",
                "application/octet-stream"
            ))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        return try {
            startActivityForResult(intent, REQUEST_PICK_FILES)
            true
        } catch (_: Exception) {
            fileChooserCallback?.onReceiveValue(null)
            fileChooserCallback = null
            toast("No file picker available")
            false
        }
    }

    fun launchDirectoryPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        try {
            startActivityForResult(intent, REQUEST_PICK_DIRECTORY)
        } catch (_: Exception) {
            toast("No directory picker available")
        }
    }

    @Deprecated("Use Activity Result API in new code; kept for WebView chooser compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_PICK_FILES -> {
                val uris = mutableListOf<Uri>()
                if (resultCode == Activity.RESULT_OK && data != null) {
                    data.data?.let { uris.add(it) }
                    data.clipData?.let { clip ->
                        for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
                    }
                }
                val callback = fileChooserCallback
                fileChooserCallback = null
                if (uris.isEmpty()) {
                    callback?.onReceiveValue(null)
                    return
                }
                callback?.onReceiveValue(uris.toTypedArray())
                importUris(uris, navigateToInstaller = true)
            }
            REQUEST_PICK_DIRECTORY -> {
                if (resultCode == Activity.RESULT_OK && data?.data != null) {
                    val treeUri = data.data!!
                    val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    try {
                        contentResolver.takePersistableUriPermission(treeUri, flags)
                    } catch (_: Exception) { }
                    val app = KimiaApp.require()
                    val current = app.prefs.get()
                    app.prefs.save(current.copy(repositoryTreeUri = treeUri.toString()))
                    app.bridgePool.execute {
                        val scan = com.kimia.apkinstaller.files.RepositoryScanner.scanTree(this, treeUri.toString())
                        router.replaceRepositoryCache(scan.entries)
                        app.emit("repository", router.listRepository())
                        app.emit("repositoryPicked", jObj("count" to com.kimia.apkinstaller.core.JNum(scan.entries.size)))
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Permissions
    // ------------------------------------------------------------------

    fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            }
        }
    }

    fun requestNotificationPermission() = maybeRequestNotificationPermission()

    fun requestLegacyStoragePermission() {
        if (Build.VERSION.SDK_INT <= 32) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQUEST_LEGACY_STORAGE)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LEGACY_STORAGE) {
            KimiaApp.require().emit("downloads", jObj("scanned" to com.kimia.apkinstaller.core.JBool(true)))
        }
    }

    // ------------------------------------------------------------------
    // Intent intake (file associations: VIEW / SEND)
    // ------------------------------------------------------------------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingOpenPage = intent.getStringExtra(JobNotifier.EXTRA_OPEN_PAGE)
        handleImportIntent(intent)
        injectBootstrap()
    }

    private fun handleImportIntent(intent: Intent?) {
        if (intent == null) return
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { uris.add(it) }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val stream: Uri? = try {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                } catch (_: Exception) { null }
                stream?.let { uris.add(it) }
            }
        }
        if (uris.isNotEmpty()) {
            importUris(uris, navigateToInstaller = true)
        }
    }

    private fun importUris(uris: List<Uri>, navigateToInstaller: Boolean) {
        val app = KimiaApp.require()
        app.bridgePool.execute {
            var imported = 0
            var rejected = 0
            for (uri in uris) {
                val name = app.imports.queryDisplayName(this, uri) ?: uri.lastPathSegment ?: ""
                if (!isPackageFileName(name)) {
                    rejected++
                    continue
                }
                try {
                    app.imports.importUri(this, uri)
                    imported++
                } catch (_: Exception) {
                    rejected++
                }
            }
            if (imported > 0) {
                app.emit("imports", JArr(app.imports.list().map { com.kimia.apkinstaller.bridge.BridgeDtos.importedToJson(it) }))
                if (navigateToInstaller) {
                    app.emit("navigate", jObj("page" to "installer".jStr()))
                }
                app.history.record(
                    type = "system", title = "Imported $imported file(s)",
                    target = null, status = "info",
                    detail = if (rejected > 0) "$rejected rejected" else null, engine = null
                )
            }
            if (rejected > 0) {
                webView.post { toast("$rejected file(s) skipped — only .apk/.xapk/.apkm are accepted") }
            }
        }
    }

    private fun isPackageFileName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".apk") || lower.endsWith(".xapk") || lower.endsWith(".apkm")
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        bridge = null
        KimiaApp.require().eventSink = null
        webView.removeJavascriptInterface(BRIDGE_NAME)
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val ASSET_HOST = "appassets.androidplatform.net"
        const val HOME_URL = "https://appassets.androidplatform.net/assets/web/index.html"
        const val BRIDGE_NAME = "KimiaNative"

        private const val REQUEST_PICK_FILES = 1001
        private const val REQUEST_PICK_DIRECTORY = 1002
        private const val REQUEST_NOTIFICATIONS = 1003
        private const val REQUEST_LEGACY_STORAGE = 1004
    }
}
