# KIMIA APK Installer — ProGuard rules
# The WebView bridge is invoked reflectively by the platform via @JavascriptInterface,
# so the bridge class and its annotated methods must never be stripped/renamed.
-keepclassmembers class com.kimia.apkinstaller.bridge.KimiaBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.kimia.apkinstaller.bridge.KimiaBridge { *; }

# Kotlin coroutine-free codebase; keep enum values used by the pure JSON layer.
-keepclassmembernames enum * { *; }
