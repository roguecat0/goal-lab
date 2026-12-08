import java.util.Properties
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.composeCompiler)
}

// Web build settings, baked into the page: -PsyncUrl=… / -PappVersion=… (sync.url in local.properties also works).
val localProps = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.reader()?.use { load(it) } }
val webSyncUrl = ((findProperty("syncUrl") as String?) ?: localProps.getProperty("sync.url", "")).trim()
val webVersion = ((findProperty("appVersion") as String?) ?: "1.7.0").trim()
fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""
val generateWebConfig by tasks.registering {
    val out = layout.buildDirectory.dir("generated/webConfig")
    val source = "package dev.littleoften\n\ninternal object WebConfig {\n    const val SYNC_URL = ${quoted(webSyncUrl)}\n    const val VERSION = ${quoted(webVersion)}\n}\n"
    inputs.property("source", source)
    outputs.dir(out)
    doLast {
        val file = out.get().file("dev/littleoften/WebConfig.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(source)
    }
}

kotlin {
    android {
        namespace = "dev.littleoften.shared"
        compileSdk = 36
        minSdk = 26
        withHostTest {}
        compilerOptions { jvmTarget = JvmTarget.JVM_11 }
    }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName = "littleoften"
        compilerOptions { optIn.add("kotlin.js.ExperimentalWasmJsInterop") }
        browser { commonWebpackConfig { outputFileName = "littleoften.js" } }
        binaries.executable()
    }
    sourceSets {
        androidMain.dependencies {
            implementation(libs.androidx.datastore.preferences)
            implementation(libs.androidx.activity.compose)
        }
        commonTest.dependencies { implementation(libs.kotlin.test) }
        commonMain.dependencies {
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources) // the web build's bundled serif font
            implementation(libs.compose.materialIconsExtended)
            implementation(libs.androidx.navigation.compose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
        }
        wasmJsMain {
            kotlin.srcDir(generateWebConfig)
            dependencies { implementation(libs.kotlinx.browser) }
        }
    }
}

compose.resources { packageOfResClass = "littleoften.shared.generated.resources" }
