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
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content { includeGroup("com.github.TeamNewPipe") }
        }
    }
}

rootProject.name = "Morphix"

include(
    ":app",
    ":core:model",
    ":core:api",
    ":core:kernel",
    ":core:designsystem",
    ":runtime:definition",
    ":runtime:engine",
    ":runtime:ui",
    ":data:youtube",
    ":data:local",
    ":media",
    ":feature:home",
    ":feature:search",
    ":feature:video",
    ":feature:channel",
    ":feature:library",
    ":feature:settings",
)
