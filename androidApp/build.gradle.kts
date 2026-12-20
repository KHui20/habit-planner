import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Permanent signing key (D30): every build, debug and release, is signed with keystore/planner.jks
// so a new APK installs over the previous one. Never change this.
val signing =
    Properties().apply {
        rootProject.file("keystore/signing.properties").inputStream().use { load(it) }
    }

android {
    namespace = "com.kyle.planner.android"
    compileSdk =
        libs.versions.android.compileSdk
            .get()
            .toInt()

    defaultConfig {
        applicationId = "com.kyle.planner"
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.android.targetSdk
                .get()
                .toInt()
        // 0.1.0 (CP1) was versionCode 1. Always raise versionCode (D24).
        versionCode = 2
        versionName = "0.1.1"
    }

    signingConfigs {
        create("planner") {
            storeFile = rootProject.file("keystore/${signing.getProperty("storeFile")}")
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("planner")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("planner")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
}
