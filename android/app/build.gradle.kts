plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.ntfyphone"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.ntfyphone"
        minSdk = 26
        targetSdk = 36
        // Bump on every build that ships so an installed APK can be identified.
        versionCode = 17
        versionName = "2.3.2.xpdevs"

    }

    // One APK per CPU: the phone gets arm64 only, the emulator slice stays for tests.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            // POC: sign the release build with the debug key so it installs anywhere.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
    // On-device neural text-to-speech (Piper VITS through sherpa-onnx).
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))
}
