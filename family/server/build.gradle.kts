import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Fedora Family's home hub: the same hub as in the parents' apps, run as a plain JVM program in a container.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

version = "0.29.1"

// The family app's code that isn't Android: the model, the protocol, and the hub itself.
sourceSets.main {
    kotlin.srcDirs("../src/main/java", "../src/hub/java")
    kotlin.include(
        "dev/darkv/fedorafamily/model/**",
        "dev/darkv/fedorafamily/net/Wire.kt",
        "dev/darkv/fedorafamily/net/Ws.kt",
        "dev/darkv/fedorafamily/net/Voice.kt",
        "dev/darkv/fedorafamily/net/WebPush.kt",
        "dev/darkv/fedorafamily/Store.kt",
        "dev/darkv/fedorafamily/hub/Hub.kt",
        "dev/darkv/fedorafamily/server/**",
    )
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}
kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_21 } }

dependencies {
    implementation(libs.serialization.json)
    implementation(libs.coroutines.core)
    implementation(libs.jmdns)
    // jmDNS logs through SLF4J; the hub prints its own lines instead.
    runtimeOnly("org.slf4j:slf4j-nop:2.0.7")
    testImplementation(libs.junit)
}

// The hub's version, for its status page.
tasks.jar { manifest { attributes("Implementation-Version" to project.version) } }

application {
    applicationName = "familyhub"
    mainClass = "dev.darkv.fedorafamily.server.MainKt"
}
