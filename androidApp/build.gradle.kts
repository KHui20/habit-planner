import com.android.build.api.artifact.SingleArtifact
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
            // D36: code shrinking, obfuscation and optimisation with R8 from 0.1.1. Debug stays unminified.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("planner")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// D36: every release build copies its R8 mapping to release-mappings/<versionName>-mapping.txt (committed), so a crash
// from that exact APK can be decoded later. The file must be committed together with the code that produced it.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val versionName = android.defaultConfig.versionName
        val copyMapping =
            tasks.register<Copy>("copyReleaseMapping") {
                from(variant.artifacts.get(SingleArtifact.OBFUSCATION_MAPPING_FILE))
                into(rootProject.layout.projectDirectory.dir("release-mappings"))
                rename { "$versionName-mapping.txt" }
            }
        tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(copyMapping) }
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
