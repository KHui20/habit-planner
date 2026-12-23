import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.sqldelight)
}

kotlin {
    android {
        namespace = "com.kyle.planner"
        compileSdk =
            libs.versions.android.compileSdk
                .get()
                .toInt()
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        withHostTest {}
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
            api(libs.sqldelight.runtime)
            implementation(libs.sqldelight.coroutines)
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.ui)
            api(libs.compose.material3)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.kotest.property)
        }
        // java.nio file access shared by the Android and desktop targets (expect/actual `fileBackedDatabase`).
        androidMain { kotlin.srcDir("src/jvmShared/kotlin") }
        androidMain.dependencies {
            implementation(libs.sqldelight.android.driver)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.androidx.activity.compose)
        }
        val desktopMain by getting {
            kotlin.srcDir("src/jvmShared/kotlin")
            dependencies {
                implementation(libs.sqldelight.sqlite.driver)
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(libs.sqldelight.sqlite.driver)
                // Skiko runtime (already used by :desktopApp) so tests can render screens with ImageComposeScene.
                implementation(compose.desktop.currentOs)
                // Compose UI test (D35): test classpath only.
                implementation(libs.compose.ui.test.junit4)
            }
        }
    }
}

sqldelight {
    databases {
        create("PlannerDatabase") {
            packageName.set("com.kyle.planner.db")
        }
    }
}

// Tests that compare against docs/spec (schema and SQL extracted from the 0.1.0 APK) find it through this property.
tasks.withType<Test>().configureEach {
    val specDir = rootProject.layout.projectDirectory.dir("docs/spec")
    inputs.dir(specDir).withPropertyName("specDir")
    systemProperty("planner.specDir", specDir.asFile.absolutePath)
    // ImportServiceTest reads the converted Asana export beside it
    inputs.dir(rootProject.layout.projectDirectory.dir("docs/import")).withPropertyName("importDir")
}
