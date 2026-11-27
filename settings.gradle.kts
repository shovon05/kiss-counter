pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "kiss-counter"

include(":core")

// Include the Android :app module when an Android SDK is available (Android Studio, CI, local.properties)
// or when an Android task is explicitly requested. This allows `:core:test` to run in pure-JVM environments.
val hasAndroidSdk = System.getenv("ANDROID_HOME") != null ||
    System.getenv("ANDROID_SDK_ROOT") != null ||
    file("local.properties").exists() ||
    file("${System.getProperty("user.home")}/Library/Android/sdk").exists()

val requestedAppTask = gradle.startParameter.taskNames.any {
    it.contains(":app") || it.contains("assemble") || it.contains("lint")
}

val invokedFromIde = providers.gradleProperty("android.injected.invoked.from.ide").isPresent

if (hasAndroidSdk || requestedAppTask || invokedFromIde) {
    include(":app")
}
