// Builds and tests only the pure Kotlin modules, with no Android SDK:
//   gradle -p tools/jvm-check test
pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories { mavenCentral() }
    versionCatalogs { create("libs") { from(files("../../gradle/libs.versions.toml")) } }
}
rootProject.name = "openband-jvm-check"
include(":core:model")
project(":core:model").projectDir = file("../../core/model")
if (file("../../metrics/build.gradle.kts").exists()) {
    include(":metrics")
    project(":metrics").projectDir = file("../../metrics")
}
