import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.camlink"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.camlink"
        minSdk = 29
        targetSdk = 35
        // GitHub Actions sets CAMLINK_BUILD (from the run number); the app compares it with the
        // latest release to offer updates. Local builds are build 3.
        val build = (System.getenv("CAMLINK_BUILD") ?: "3").toInt()
        versionCode = build
        versionName = "0.3.$build"
        // Where the app looks for updates (GitHub releases).
        buildConfigField("String", "UPDATE_REPO", "\"giridhargshetty/camAI-Brain\"")
        // MediaPipe ships native code for every ABI; phones only need ARM.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    // MediaPipe memory-maps its models, so keep them uncompressed in the APK.
    androidResources { noCompress += listOf("tflite", "task") }

    // One fixed key, so every build (yours, CI's) can install over the previous one.
    // It is a debug-grade key kept in the repo on purpose: see keystore/README.md.
    signingConfigs {
        create("camlink") {
            storeFile = rootProject.file("keystore/camlink.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("camlink") }
        release {
            signingConfig = signingConfigs.getByName("camlink")
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // 0.10.x rather than 1.x: 1.x pulls in an on-device LLM runtime this app doesn't need.
    implementation("com.google.mediapipe:tasks-vision:0.10.35")
}
