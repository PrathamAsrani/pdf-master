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
        // Tesseract4Android publishes only here. Scoped to that one group so
        // nothing else in the build can be resolved from JitPack.
        maven {
            url = uri("https://jitpack.io")
            content { includeGroup("cz.adaptech.tesseract4android") }
        }
    }
}

rootProject.name = "PDFMaster"

include(":app")
include(":core:model")
include(":core:design")
include(":core:pdf")
include(":core:data")
include(":core:billing")
include(":core:ai")
include(":feature:home")
include(":feature:reader")
include(":feature:scan")
