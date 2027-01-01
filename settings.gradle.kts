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
    }
}
rootProject.name = "openband"

include(":app", ":core:model")

// Feature modules join the build as soon as their build file exists.
listOf("metrics", "band", "ui", "ai").forEach { name ->
    if (file("$name/build.gradle.kts").exists()) include(":$name")
}
