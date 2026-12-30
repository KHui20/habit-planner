import com.android.build.api.artifact.SingleArtifact
import java.util.Properties
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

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
        versionCode = 3
        versionName = "0.2.0"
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

// D36: the R8 mapping of every SHIPPED release APK is committed, gzipped, as
// release-mappings/<versionName>-mapping.txt.gz, so a crash from that exact APK can be decoded later. Ordinary
// release builds must not touch those files: saving one is an explicit step, run for the build that is handed out
// (`assembleRelease -PsaveReleaseMapping`), and it refuses to replace a different mapping already saved for the same
// version.
val saveReleaseMapping = providers.gradleProperty("saveReleaseMapping").isPresent

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val versionName = android.defaultConfig.versionName
        val mapping = variant.artifacts.get(SingleArtifact.OBFUSCATION_MAPPING_FILE)
        val saved = rootProject.layout.projectDirectory.file("release-mappings/$versionName-mapping.txt.gz")
        val copyMapping =
            tasks.register("copyReleaseMapping") {
                inputs.file(mapping)
                doLast {
                    val from = mapping.get().asFile.readBytes()
                    val to = saved.asFile
                    if (to.exists()) {
                        // compared uncompressed; a file that holds this mapping already is left as it is
                        check(GZIPInputStream(to.inputStream()).use { it.readBytes() }.contentEquals(from)) {
                            "$to holds the mapping of another build of version $versionName; it is not overwritten. " +
                                "Raise versionName, or delete the file if that build was never handed out."
                        }
                    } else {
                        to.parentFile.mkdirs()
                        // Java's gzip header carries no name or time: the same mapping gives the same bytes
                        GZIPOutputStream(to.outputStream()).use { it.write(from) }
                    }
                }
            }
        if (saveReleaseMapping) {
            tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(copyMapping) }
        }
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
