import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Read optional signing config from signing.properties or env vars at release build time.
// Debug builds are signed with the standard Android debug key so CI can build without secrets.
val signingProps = Properties().apply {
    val f = rootProject.file("signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? =
    signingProps.getProperty(key) ?: System.getenv(env)?.takeIf { it.isNotBlank() }

android {
    namespace = "com.kimia.apkinstaller"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kimia.apkinstaller"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val storeFilePath = signingValue("storeFile", "KIMIA_KEYSTORE_PATH")
            if (!storeFilePath.isNullOrBlank()) {
                storeFile = file(storeFilePath)
                storePassword = signingValue("storePassword", "KIMIA_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "KIMIA_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "KIMIA_KEY_PASSWORD")
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/AL2.0",
            "META-INF/LGPL2.1"
        )
    }

    // Copy the compiled web frontend into the APK assets.
    // Source lives in <repo>/web-src; compiled output is committed to src/main/assets/web
    // so the APK builds without Node. Run scripts/build-web.sh after editing web-src.
}

dependencies {
    // Intentionally minimal: the UI is a WebView, so no UI/toolkit libraries are needed.
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    // WebViewAssetLoader serves assets/web over a secure https origin (appassets.androidplatform.net).
    implementation(libs.androidx.webkit)
    // SAF directory walking for the APK Repository scanner.
    implementation(libs.androidx.documentfile)
    testImplementation(libs.junit)
}
