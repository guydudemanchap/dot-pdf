plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Each GitHub build gets a higher version code, so a new APK installs over the old one.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "app.dottools"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.dottools"
        minSdk = 28
        targetSdk = 36
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }

    // The signing key comes from GitHub's secret storage (DOT_KEYSTORE_BASE64 and DOT_KEYSTORE_PASSWORD),
    // decoded by the workflow into the file named by DOT_KEYSTORE. Until those secrets exist, the old
    // key file in keystore/ is used, so builds keep working; it will be removed once they do.
    val keyPath = System.getenv("DOT_KEYSTORE")?.takeIf { it.isNotEmpty() }
    val keyFile = keyPath?.let { file(it) } ?: rootProject.file("keystore/dotpdf.jks").takeIf { it.exists() }
    val keyPassword = System.getenv("DOT_KEYSTORE_PASSWORD")?.takeIf { it.isNotEmpty() } ?: "dotpdf-release"
    signingConfigs {
        create("personal") {
            if (keyFile != null) {
                storeFile = keyFile
                storePassword = keyPassword
                keyAlias = "dotpdf"
                this.keyPassword = keyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keyFile != null) signingConfigs.getByName("personal") else null
        }
        debug {
            if (keyFile != null) signingConfig = signingConfigs.getByName("personal")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-service:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Making sealed videos smaller: decode, resize and encode again, all on the phone.
    implementation("androidx.media3:media3-transformer:1.8.0")
    implementation("androidx.media3:media3-effect:1.8.0")
    implementation("androidx.media3:media3-muxer:1.8.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-datasource:1.8.0")
    implementation("androidx.media3:media3-common:1.8.0")

    // The chamber's camera: photos go from the camera to memory to a sealed file.
    val camerax = "1.4.2"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // Nothing Phone (4a) Glyph Bar SDK (DEVICE_25111 A1..A6).
    implementation(files("libs/GlyphMatrixSDK.aar"))

    testImplementation("junit:junit:4.13.2")
}
