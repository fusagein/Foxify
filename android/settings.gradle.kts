pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Prebuilt libbox.aar builds of sing-box (the same engine the Windows client ships).
        maven("https://jitpack.io")
    }
}

rootProject.name = "Foxify"
include(":app")
