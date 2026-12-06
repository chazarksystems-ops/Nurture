// Lets the learner core build and test on its own, with no Android SDK:
//   cd zero && ../gradlew test pilot
// The app build includes this folder as the :zero module and ignores this file.
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories { mavenCentral() }
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
}
rootProject.name = "nurture-zero"
