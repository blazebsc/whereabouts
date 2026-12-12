import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvm("desktop") {
        compilerOptions.jvmTarget = JvmTarget.JVM_21
    }

    sourceSets {
        val desktopMain by getting
        desktopMain.dependencies {
            implementation(project(":shared"))
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.core)
            implementation(compose.desktop.currentOs)
            implementation(libs.jetbrains.compose.foundation)
            implementation(libs.jetbrains.compose.material)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.maps.maplibre.compose)
            implementation(libs.navigation3.runtime)
            implementation(libs.navigation3.ui)
            implementation(libs.lifecycle.viewmodel.navigation3)
            implementation(project.dependencies.platform(libs.okhttp.bom))
            implementation(libs.okhttp)
            // StatusNotifierItem tray (DesktopTray) — same dbus-java the
            // shared module's GeoClue/portal clients use (compile-time
            // here since shared declares it implementation-only).
            implementation("com.github.hypfvieh:dbus-java-core:5.2.2")
            implementation("com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.2.2")
            // MapLibre desktop needs its per-platform native runtime on the
            // classpath (FFI .so + LWJGL natives); Compose presents via
            // OpenGL on Linux. Host-based, mirrors upstream's demo app.
            val hostOs = System.getProperty("os.name").lowercase()
            val hostArch = System.getProperty("os.arch").lowercase()
            val mlSuffix = when {
                hostOs.startsWith("linux") && hostArch in listOf("amd64", "x86_64") -> "linux-x64"
                hostOs.startsWith("linux") -> "linux-arm64"
                hostOs.startsWith("windows") && hostArch in listOf("amd64", "x86_64") -> "windows-x64"
                hostOs.startsWith("windows") -> "windows-arm64"
                else -> "macos-arm64"
            }
            runtimeOnly("org.maplibre.compose:maplibre-compose-runtime-vulkan-$mlSuffix:${libs.versions.mapsMapLibreCompose.get()}")
        }
    }

    jvmToolchain(21)
}

compose.desktop {
    application {
        mainClass = "app.paralino.desktop.MainKt"
        jvmArgs += "--enable-native-access=ALL-UNNAMED"
        nativeDistributions {
            packageName = "paralino-desktop"
            packageVersion = "1.0.0"
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb)
            linux {
                // dbus-java SASL auth needs UnixSystem (same as upstream
                // MapLibre demo's linux block).
                modules("jdk.security.auth")
            }
        }
    }
}
