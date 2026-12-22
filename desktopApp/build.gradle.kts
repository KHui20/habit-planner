import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    sourceSets {
        val desktopMain by getting {
            dependencies {
                implementation(project(":shared"))
                implementation(compose.desktop.currentOs)
                // Dispatchers.Main for Compose on the desktop (D33).
                implementation(libs.kotlinx.coroutines.swing)
                // Bundle the Windows runtime so the uber jar built on Linux also runs on Windows.
                implementation(libs.compose.desktop.windows.x64)
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.kyle.planner.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Planner"
            packageVersion = "0.1.1"
        }
    }
}
