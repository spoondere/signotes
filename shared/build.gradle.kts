import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room3)
}

kotlin {
    // Android: library target consumed by :androidApp (AGP 9 layout)
    androidLibrary {
        namespace = "app.signotes.shared"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        androidResources { enable = true }
    }

    // iOS: built on a Mac with Xcode; exposes the Shared framework to iosApp
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    // Desktop: Windows, macOS, Linux
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.resources)
            implementation(libs.room3.runtime)
            implementation(libs.sqlite.bundled)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
        }
        androidMain.dependencies {
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.biometric)
            implementation(libs.androidx.fragment)
            implementation(libs.androidx.browser)
            implementation(libs.androidx.graphics.core)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.mlkit.digital.ink)
            implementation(libs.androidx.motionprediction)
            // Boox hardware pen (milestone 13). 1.5.x: older 1.4 builds get no pen events on recent
            // Boox firmware; onyxsdk-pen 1.5 carries its own native touch reader. Transitive (the pen
            // needs onyxsdk-pen-core, -baselite and -commons-io), minus what isn't served any more
            // (JCenter-only easypermissions) or isn't needed, as other working Boox apps do.
            val onyxExcludes: ExternalModuleDependency.() -> Unit = {
                exclude(group = "pub.devrel")
                exclude(group = "com.android.support")
                exclude(group = "com.tencent", module = "mmkv")
                exclude(group = "com.onyx.android.sdk", module = "onyxsdk-geometry")
            }
            implementation("com.onyx.android.sdk:onyxsdk-pen:1.5.5", onyxExcludes)
            implementation("com.onyx.android.sdk:onyxsdk-device:1.3.6", onyxExcludes)
            implementation("io.reactivex.rxjava2:rxjava:2.2.21")
            implementation("io.reactivex.rxjava2:rxandroid:2.1.1")
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.kotlinx.coroutines.swing)
                implementation(libs.ktor.client.java)
            }
        }
    }
}

dependencies {
    add("kspAndroid", libs.room3.compiler)
    add("kspIosArm64", libs.room3.compiler)
    add("kspIosSimulatorArm64", libs.room3.compiler)
    add("kspDesktop", libs.room3.compiler)
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

compose.resources {
    packageOfResClass = "app.signotes.resources"
    publicResClass = false
}

// Version and author: read from shared/src/commonMain/kotlin/app/signotes/AppInfo.kt, the one place they are set.
val appInfoText = rootProject.file("shared/src/commonMain/kotlin/app/signotes/AppInfo.kt").readText()
fun appInfo(field: String): String = Regex(field + " = \"([^\"]+)\"").find(appInfoText)?.groupValues?.get(1)
    ?: error("AppInfo.kt has no $field")

compose.desktop {
    application {
        mainClass = "app.signotes.MainKt"
        // Installers need a full JDK with jpackage. Android Studio's bundled runtime (jbr) has none,
        // so point at one in ~/.gradle/gradle.properties:  signotes.packagingJdk=C:/Program Files/Eclipse Adoptium/jdk-21...
        // Without the property, the JDK running Gradle is used.
        providers.gradleProperty("signotes.packagingJdk").orNull?.let { javaHome = it }
        // Release builds keep every class: Room, kotlinx.serialization and Ktor rely on reflection
        // and generated code that ProGuard would strip.
        buildTypes.release.proguard { isEnabled.set(false) }
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "Signotes"
            // MSI and DMG need MAJOR > 0. Set in AppInfo.kt.
            packageVersion = appInfo("VERSION")
            description = "Page-based handwritten notes"
            vendor = appInfo("AUTHOR")
            copyright = appInfo("COPYRIGHT")
            // The whole runtime: sync uses java.net.http and jdk.httpserver, HTTPS needs the EC
            // ciphers, and listing modules by hand breaks when a JDK moves one.
            includeAllModules = true
            windows {
                iconFile.set(project.file("icons/signotes.ico"))
                menu = true
                menuGroup = "Signotes"
                shortcut = true
                perUserInstall = true // no admin rights needed
                dirChooser = true
                // Keep this the same for every release so a new installer upgrades the old one.
                upgradeUuid = "8D3C5A3E-6F0B-4B7E-9C1A-5E2F7D4A9B61"
            }
            macOS {
                iconFile.set(project.file("icons/signotes.icns"))
                bundleID = "app.signotes.desktop"
            }
            linux {
                iconFile.set(project.file("icons/signotes.png"))
            }
        }
    }
}
