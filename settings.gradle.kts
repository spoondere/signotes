rootProject.name = "Signotes"

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // Onyx Boox pen SDK (milestone 13), only for that group.
        maven("https://repo.boox.com/repository/maven-public/") {
            content { includeGroup("com.onyx.android.sdk") }
        }
        // The same repository over plain HTTP: some versions are only served that way.
        maven("http://repo.boox.com/repository/maven-public/") {
            isAllowInsecureProtocol = true
            content { includeGroup("com.onyx.android.sdk") }
        }
    }
}

include(":shared")
include(":androidApp")
