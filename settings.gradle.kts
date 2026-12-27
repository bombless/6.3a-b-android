pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }

    // Keep plugin resolution independent from Gradle Plugin Portal marker artifacts.
    // This also makes the project work with the Gradle 9.1.0 installation used by
    // local builds and CI.
    resolutionStrategy {
        eachPlugin {
            when (requested.id.id) {
                "com.android.application" -> useModule("com.android.tools.build:gradle:9.0.1")
                "org.jetbrains.kotlin.plugin.compose" -> useModule("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.2.10")
            }
        }
    }
}
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "b-android"
include(":app")
