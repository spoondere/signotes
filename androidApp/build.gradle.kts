plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

// Version and author: read from shared/src/commonMain/kotlin/app/signotes/AppInfo.kt, the one place they are set.
val appInfoText = rootProject.file("shared/src/commonMain/kotlin/app/signotes/AppInfo.kt").readText()
fun appInfo(field: String): String = Regex(field + " = \"([^\"]+)\"").find(appInfoText)?.groupValues?.get(1)
    ?: error("AppInfo.kt has no $field")

android {
    // The Boox pen SDK brings native libraries; if another library ships the same one, keep one copy.
    packaging { jniLibs { pickFirsts += setOf("**/*.so") } }
    namespace = "app.signotes.android"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "app.signotes"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionName = appInfo("VERSION")
        // Public numbering starts at 1,000,000 + MAJOR·10000 + MINOR·100 + PATCH (1.0.0 → 1000000), so
        // every public build is above the development builds (dev 1.6.4 was 10604) and keeps growing.
        versionCode = versionName!!.split(".").map { it.toInt() }.let { (a, b, c) -> 1_000_000 + a * 10000 + b * 100 + c }
    }

    // Release signing from the environment (the CI workflow sets these from repository secrets).
    // Without them, a release build comes out unsigned and Android won't install it.
    val keystore = providers.environmentVariable("SIGNOTES_KEYSTORE").orNull
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = providers.environmentVariable("SIGNOTES_KEYSTORE_PASSWORD").orNull
            keyAlias = providers.environmentVariable("SIGNOTES_KEY_ALIAS").orNull
            keyPassword = providers.environmentVariable("SIGNOTES_KEY_PASSWORD").orNull
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }
}

dependencies {
    implementation(projects.shared)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.work)
    // Lets the Boox pen SDK reach the hidden Android APIs it relies on (used only on Boox devices).
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
}
