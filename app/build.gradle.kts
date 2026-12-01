
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

// --------------------------------------------------
// Release signing configuration
// --------------------------------------------------

val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore.properties")

if (keystorePropertiesFile.exists()) {
    keystorePropertiesFile.inputStream().use {
        keystoreProperties.load(it)
    }
}

android {
    namespace = "com.nexkey.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.nexkey.app"
        minSdk = 26
        targetSdk = 36

        versionCode = 1
        versionName = "1.0.0-beta"
    }

    // --------------------------------------------------
    // Signing
    // --------------------------------------------------

    signingConfigs {
        create("release") {
            val storePath = keystoreProperties.getProperty("storeFile")

            if (!storePath.isNullOrBlank()) {
                storeFile = rootProject.file(storePath)
            }

            storePassword = keystoreProperties.getProperty("storePassword")
            keyAlias = keystoreProperties.getProperty("keyAlias")
            keyPassword = keystoreProperties.getProperty("keyPassword")
        }
    }

    // --------------------------------------------------
    // Build types
    // --------------------------------------------------

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")

            isMinifyEnabled = false

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    // --------------------------------------------------
    // Java compatibility
    // --------------------------------------------------

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // --------------------------------------------------
    // Jetpack Compose
    // --------------------------------------------------

    buildFeatures {
        compose = true
        aidl = false
        buildConfig = false
        shaders = false
    }

    // --------------------------------------------------
    // Packaging
    // --------------------------------------------------

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// --------------------------------------------------
// Kotlin
// --------------------------------------------------

kotlin {
    jvmToolchain(17)
}

// --------------------------------------------------
// Dependencies
// --------------------------------------------------

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)

    implementation(composeBom)
    androidTestImplementation(composeBom)

    // Core Android dependencies
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    // Architecture Components
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Jetpack Compose
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    // Compose tooling
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Instrumented UI tests
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Local tests
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    // Instrumented tests
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)

    // Navigation 3
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}
