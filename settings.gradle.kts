pluginManagement {
    includeBuild("build-logic")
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
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "Curetto"

include(":app")
include(":bridge-app")
include(":core:model")
include(":core:addon-api")
include(":core:database")
include(":core:datastore")
include(":core:scanner")
include(":core:playback")
include(":core:stats")
include(":core:designsystem")
include(":feature:library")
include(":feature:player")
include(":feature:stats")
include(":feature:settings")
