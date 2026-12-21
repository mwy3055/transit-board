pluginManagement {
    repositories {
        maven {
            url = uri("hsk-maven")
            content { includeGroup("io.github.hsk.updater") }
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven {
            url = uri("hsk-maven")
            content { includeGroup("io.github.hsk.updater") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "TransitBoard"
include(":app")
