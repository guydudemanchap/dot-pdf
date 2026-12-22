plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Each GitHub build gets a higher version code, so a new APK installs over the old one.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "app.dotpdf"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.dotpdf"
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

    packaging {
        resources {
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
        }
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
    implementation("androidx.compose.material3:material3")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // PDF editing: annotations, forms, page tools, merge, compress, passwords
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Camera document scanner with edge detection (Google Play services)
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")

    testImplementation("junit:junit:4.13.2")
}
