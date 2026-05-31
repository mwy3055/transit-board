pluginManagement {
    repositories {
        val localMavenRepo = file("build/local-maven")
        if (localMavenRepo.exists()) {
            maven {
                url = uri(localMavenRepo)
            }
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        val localMavenRepo = file("build/local-maven")
        if (localMavenRepo.exists()) {
            maven {
                url = uri(localMavenRepo)
            }
            exclusiveContent {
                forRepository {
                    maven {
                        url = uri(localMavenRepo)
                    }
                }
                filter {
                    includeVersion("commons-codec", "commons-codec", "1.15")
                    includeVersion("org.apache.commons", "commons-parent", "52")
                    includeVersion("org.apache", "apache", "23")
                    includeVersion("org.jetbrains.kotlinx", "kotlinx-serialization-core-jvm", "1.8.1")
                    includeVersion("org.jetbrains.kotlinx", "kotlinx-serialization-json-jvm", "1.8.1")
                    includeVersion("org.jetbrains.kotlinx", "kotlinx-serialization-bom", "1.8.1")
                    includeVersion("com.google.auto.value", "auto-value-annotations", "1.6.3")
                    includeVersion("com.google.auto.value", "auto-value-parent", "1.6.3")
                    includeVersion("com.google.auto", "auto-parent", "6")
                    includeVersion("com.google.auto", "auto-parent", "7")
                    includeVersion("com.google.guava", "guava", "33.2.1-jre")
                    includeVersion("com.google.guava", "guava-parent", "33.2.1-jre")
                    includeVersion("com.google.errorprone", "error_prone_annotations", "2.26.1")
                    includeVersion("com.google.errorprone", "error_prone_parent", "2.26.1")
                    includeVersion("com.google.devtools.ksp", "symbol-processing-aa-embeddable", "2.3.5")
                    includeVersion("org.jetbrains.kotlin", "kotlin-stdlib", "2.3.0-RC")
                    includeVersion(
                        "org.jetbrains.intellij.deps.kotlinx",
                        "kotlinx-coroutines-core-jvm",
                        "1.8.0-intellij-14",
                    )
                    includeVersion(
                        "org.jetbrains.intellij.deps.kotlinx",
                        "kotlinx-coroutines-bom",
                        "1.8.0-intellij-14",
                    )
                }
            }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "TransitBoard"
include(":app")
