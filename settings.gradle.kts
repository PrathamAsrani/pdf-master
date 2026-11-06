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

rootProject.name = "PDFMaster"

include(":app")
include(":core:model")
include(":core:design")
include(":core:pdf")
include(":core:office")
include(":core:data")
include(":core:billing")
include(":feature:home")
include(":feature:reader")
include(":feature:scan")
include(":feature:convert")
include(":feature:edit")
include(":feature:word")
include(":feature:organise")
include(":feature:images")
include(":feature:sheet")
include(":feature:archive")
include(":feature:ask")
