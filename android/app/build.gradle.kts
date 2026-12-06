import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from the environment or android/keystore.properties, which is
// gitignored. Nothing secret is ever committed. Without credentials the release build
// is left unsigned instead of quietly falling back to the debug key.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) FileInputStream(file).use { load(it) }
}

fun signingSetting(name: String, env: String): String? =
    (System.getenv(env) ?: keystoreProperties.getProperty(name))
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

val releaseStoreFile = signingSetting("storeFile", "NTFY_PHONE_KEYSTORE")
val releaseStorePassword = signingSetting("storePassword", "NTFY_PHONE_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingSetting("keyAlias", "NTFY_PHONE_KEY_ALIAS")
val releaseKeyPassword = signingSetting("keyPassword", "NTFY_PHONE_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { it != null }

android {
    namespace = "dev.ntfyphone"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.ntfyphone"
        minSdk = 26
        targetSdk = 36
        // Bump on every build that ships so an installed APK can be identified.
        versionCode = 18
        versionName = "2.4.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                // Relative storeFile paths are relative to android/, where keystore.properties lives.
                storeFile = rootProject.file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // Never the debug key: Play rejects a debug-signed release outright.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // Native libraries stay uncompressed so they can be memory-mapped and correctly
    // aligned, which is required for 16 KB page-size devices.
    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
    // On-device neural text-to-speech (Piper VITS through sherpa-onnx).
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))

    // JVM unit tests only: no Android framework is needed by the tested code.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
