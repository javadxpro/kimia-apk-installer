package com.kimia.apkinstaller.bridge

import android.webkit.JavascriptInterface
import com.kimia.apkinstaller.KimiaApp
import com.kimia.apkinstaller.core.JNull
import com.kimia.apkinstaller.core.JObj
import com.kimia.apkinstaller.core.JStr
import com.kimia.apkinstaller.core.JsonParser
import com.kimia.apkinstaller.core.JsonWriter
import com.kimia.apkinstaller.core.JsonValue
import com.kimia.apkinstaller.core.obj
import com.kimia.apkinstaller.core.str

/**
 * The single JavaScriptInterface entry point.
 *
 * Security properties:
 *  - Only one method is exposed to JS (`postMessage`); everything routes
 *    through [BridgeRouter]'s allow-list. There is NO shell passthrough.
 *  - Every request must carry the per-launch token injected into the page
 *    by MainActivity; the WebView only ever loads our own bundled assets.
 *  - Heavy work runs on the bridge thread pool; replies are delivered on
 *    the WebView thread via evaluateJavascript.
 *  - ProGuard keeps this class (see proguard-rules.pro).
 *
 * Protocol (JS -> native):
 *   {"id":"<req-id>","token":"<token>","method":"<name>","params":{...}}
 * Protocol (native -> JS, via window.KimiaNativeBridge.onNativeResult):
 *   response: {"id":"<req-id>","ok":true,"data":...}
 *           | {"id":"<req-id>","ok":false,"error":{"code":"...","message":"..."}}
 *   event:    {"event":"<name>","data":...}
 */
class KimiaBridge(
    private val router: BridgeRouter,
    private val expectedToken: String,
    private val deliverToWebView: (String) -> Unit
) {
    @JavascriptInterface
    fun postMessage(raw: String) {
        val parsed = try {
            JsonParser.parse(raw).obj()
        } catch (_: Exception) {
            null
        }
        if (parsed == null) return // malformed frame: drop silently

        val id = parsed.str("id") ?: return
        val method = parsed.str("method") ?: run {
            replyError(id, "BAD_REQUEST", "Missing method")
            return
        }
        val token = parsed.str("token")
        if (token == null || token != expectedToken) {
            replyError(id, "AUTH", "Invalid bridge token")
            return
        }
        val params = parsed.obj("params") ?: JObj(linkedMapOf())

        KimiaApp.require().bridgePool.execute {
            try {
                val data = router.dispatch(method, params)
                val payload = JsonWriter.write(
                    com.kimia.apkinstaller.core.jObj(
                        "id" to JStr(id),
                        "ok" to com.kimia.apkinstaller.core.JBool(true),
                        "data" to (data ?: JNull)
                    )
                )
                deliverToWebView(payload)
            } catch (e: BridgeException) {
                replyError(id, e.code, e.message ?: e.code)
            } catch (e: Exception) {
                replyError(id, "INTERNAL", e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun emitEvent(name: String, data: JsonValue) {
        val payload = JsonWriter.write(
            com.kimia.apkinstaller.core.jObj(
                "event" to JStr(name),
                "data" to data
            )
        )
        deliverToWebView(payload)
    }

    private fun replyError(id: String, code: String, message: String) {
        val payload = JsonWriter.write(
            com.kimia.apkinstaller.core.jObj(
                "id" to JStr(id),
                "ok" to com.kimia.apkinstaller.core.JBool(false),
                "error" to com.kimia.apkinstaller.core.jObj(
                    "code" to JStr(code),
                    "message" to JStr(message)
                )
            )
        )
        deliverToWebView(payload)
    }
}

class BridgeException(val code: String, message: String? = null) : Exception(message ?: code)
