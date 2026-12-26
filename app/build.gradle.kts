plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.corbin.pocketagent"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.corbin.pocketagent"
        minSdk = 26
        targetSdk = 35
        versionCode = 46
        versionName = "1.27.0"
        // Real GitHub API by default; a local stub can be set for emulator proof builds only.
        manifestPlaceholders["githubApiBase"] = System.getenv("ROOK_GITHUB_API_BASE") ?: "https://api.github.com"
        // Public releases API for in-app updates. Local test builds can override; CI uses GitHub.
        fun escUpdate(s: String) = s.trim().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "")
        val updateApi = escUpdate(System.getenv("ROOK_UPDATE_API_BASE") ?: "https://api.github.com")
        buildConfigField("String", "UPDATE_API_BASE", "\"$updateApi\"")

        // Built-in model keys come from the build environment only (GitHub Actions secrets).
        // They are never in the repo and never printed in logs.
        fun esc(s: String) = s.trim().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "")
        val geminiKey = esc(System.getenv("GOOGLE_GEMINI_API_KEY") ?: "")
        val nvidiaKey = esc(System.getenv("NVIDIA_API_KEY") ?: "")
        val kitaniKey = esc(System.getenv("KITANI_API_KEY") ?: "")
        // Shared memory encryption key. Baked at build time like the model keys; a stable fallback
        // keeps phone and laptop on the same key when the repo secret is not set.
        val syncKeyEnv = (System.getenv("ROOK_SYNC_KEY") ?: "").trim()
        val syncKey = esc(if (syncKeyEnv.isNotEmpty()) syncKeyEnv else "rook-sync-key-v1-4f8a2c91d7b35e60")
        buildConfigField("String", "GOOGLE_GEMINI_API_KEY", "\"$geminiKey\"")
        buildConfigField("String", "NVIDIA_API_KEY", "\"$nvidiaKey\"")
        buildConfigField("String", "KITANI_API_KEY", "\"$kitaniKey\"")
        buildConfigField("String", "SYNC_KEY", "\"$syncKey\"")
        // LRW money and mail keys from GitHub Actions secrets at build time only.
        val stripeRestricted = esc(System.getenv("STRIPE_RESTRICTED_KEY") ?: "")
        val stripeWebhook = esc(System.getenv("STRIPE_WEBHOOK_SECRET") ?: "")
        val agentmailKey = esc(System.getenv("AGENTMAIL_API_KEY") ?: "")
        val tavilyKey = esc(System.getenv("TAVILY_API_KEY") ?: "")
        buildConfigField("String", "STRIPE_RESTRICTED_KEY", "\"$stripeRestricted\"")
        buildConfigField("String", "STRIPE_WEBHOOK_SECRET", "\"$stripeWebhook\"")
        buildConfigField("String", "AGENTMAIL_API_KEY", "\"$agentmailKey\"")
        buildConfigField("String", "TAVILY_API_KEY", "\"$tavilyKey\"")
        // Local emulator test hook only. CI never sets FIXER_MOCK_BASE_URL, so release builds have "".
        val mockBase = esc(System.getenv("FIXER_MOCK_BASE_URL") ?: "")
        buildConfigField("String", "MOCK_BASE_URL", "\"$mockBase\"")
        // Test proof builds only: forces vision calls to fail with HTTP 401. Release CI leaves this false.
        val visionForceFail = (System.getenv("ROOK_VISION_FORCE_FAILURE") ?: "false").trim().equals("true", ignoreCase = true)
        buildConfigField("boolean", "VISION_FORCE_FAILURE", visionForceFail.toString())
        // Optional Google OAuth desktop-app client (can also be pasted once in Settings > Google sign-in).
        val googleClientId = esc(System.getenv("GOOGLE_OAUTH_CLIENT_ID") ?: "")
        val googleClientSecret = esc(System.getenv("GOOGLE_OAUTH_CLIENT_SECRET") ?: "")
        buildConfigField("String", "GOOGLE_OAUTH_CLIENT_ID", "\"$googleClientId\"")
        buildConfigField("String", "GOOGLE_OAUTH_CLIENT_SECRET", "\"$googleClientSecret\"")
    }

    // Release signing key comes from the environment only. Never from the repo.
    // Local: KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD
    // CI: the workflow writes a keystore to a temp path and sets these.
    val ksPath = System.getenv("KEYSTORE_FILE")
    val ksFile = if (ksPath != null) file(ksPath) else null
    val hasReleaseKey = ksFile != null && ksFile.exists() && System.getenv("KEYSTORE_PASSWORD") != null

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = ksFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS") ?: "pocket"
                keyPassword = System.getenv("KEY_PASSWORD") ?: System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.yaml:snakeyaml:2.2")
}
