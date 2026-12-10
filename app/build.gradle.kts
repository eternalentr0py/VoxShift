plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Optional stable signing key for CI (so updates install over each other).
// Set VOXSHIFT_KEYSTORE (path), VOXSHIFT_KS_PASS, VOXSHIFT_KEY_ALIAS, VOXSHIFT_KEY_PASS.
val ciKeystore: String? = System.getenv("VOXSHIFT_KEYSTORE")?.takeIf { it.isNotBlank() }

android {
    namespace = "dev.voxshift.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.voxshift.app"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        if (ciKeystore != null) {
            create("ci") {
                storeFile = file(ciKeystore)
                storePassword = System.getenv("VOXSHIFT_KS_PASS")
                keyAlias = System.getenv("VOXSHIFT_KEY_ALIAS")
                keyPassword = System.getenv("VOXSHIFT_KEY_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (ciKeystore != null) signingConfigs.getByName("ci") else signingConfigs.getByName("debug")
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
        compose = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":core"))
    // Xposed API classes are provided by LSPosed at runtime; the stub is compile-only.
    compileOnly(project(":xposed-stub"))

    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // On-device AI engine (bring your own streaming model, see docs/ONDEVICE_MODELS.md)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
