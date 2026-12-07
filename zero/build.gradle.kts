// The near-zero learner core: plain Kotlin, no Android, no model, no network.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }

// The headless pilot: `../gradlew pilot` (or `gradlew :zero:pilot` from the app build).
tasks.register<JavaExec>("pilot") {
    group = "verification"
    description = "Runs the headless near-zero pilot and prints its receipt."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.nurture.zero.pilot.PilotKt")
    // -Pagents=200 runs more agents per condition (default 30).
    (findProperty("agents") as String?)?.let { args(it) }
}

// First-session pacing study: `../gradlew pace` (-Pagents=500 for more simulated users).
tasks.register<JavaExec>("pace") {
    group = "verification"
    description = "Simulates a first session and prints how soon a user sees learning."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.nurture.zero.pilot.PaceKt")
    (findProperty("agents") as String?)?.let { args(it) }
}
