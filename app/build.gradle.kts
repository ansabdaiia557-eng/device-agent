plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    lint { abortOnError = false; checkReleaseBuilds = false }
    namespace = "com.anas.deviceagent"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.anas.deviceagent"
        minSdk = 26
        targetSdk = 34
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 113
        versionName = "0." + (System.getenv("VERSION_CODE")?.toIntOrNull() ?: 113)
    }
    signingConfigs {
        create("fixed") {
            storeFile = file("../device-agent.keystore")
            storePassword = "deviceagent"
            keyAlias = "deviceagent"
            keyPassword = "deviceagent"
            // sign with every scheme Android understands, so an installer that is
            // picky about one of them still has another to fall back on
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }
    // his phone is arm64 (realme 7 Pro); shipping the other CPU architectures
    // would add ~55MB of native libraries for no reason
    defaultConfig {
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("fixed")
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // on-device person cut-out for his own lock screen photo: the u2netp model ships in the
    // APK as an asset and runs through ONNX Runtime on the device, fully offline, no account,
    // no Play services download
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
}
