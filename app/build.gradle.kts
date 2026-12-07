plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.rk.betanalyst"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.rk.betanalyst"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.3"
        // Google Cloud project NUMBER for Play Integrity (public, not a secret). 0 = not set up: no app check is sent.
        // Set it in gradle.properties or ~/.gradle/gradle.properties: playIntegrityCloudProject=123456789012
        val integrityProject = (project.findProperty("playIntegrityCloudProject") as String?)?.trim()?.toLongOrNull() ?: 0L
        buildConfigField("long", "PLAY_INTEGRITY_CLOUD_PROJECT", "${integrityProject}L")
    }
    signingConfigs {
        // Automated builds pass the owner's fixed debug keystore through DEBUG_KEYSTORE_FILE so every
        // build installs over the last. Without it (Android Studio, forks) the default debug key is used.
        getByName("debug") {
            val fixedKeystore = System.getenv("DEBUG_KEYSTORE_FILE")
            if (!fixedKeystore.isNullOrBlank() && file(fixedKeystore).exists()) {
                storeFile = file(fixedKeystore)
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        // Release key: its certificate is what the server's ALLOWED_CERT_SHA256 accepts. Never committed: the four values come from
        // environment variables (CI secrets or your shell). Without them the release build is left unsigned.
        val releaseStore = System.getenv("RELEASE_KEYSTORE_FILE")
        if (!releaseStore.isNullOrBlank() && file(releaseStore).exists()) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            // R8: shrink, optimise and obfuscate (class, method and field names become meaningless), remove unused resources
            // (most of material-icons-extended). Second line of defence after moving the prompts and the key to the server.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            isDebuggable = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.googleid)
    implementation(libs.play.integrity)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.svg)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.androidx.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
