plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    // The Android app supplies onnxruntime-android at run time (same ai.onnxruntime API); the
    // desktop build runs the real model in the unit tests.
    compileOnly(libs.onnxruntime.jvm)

    testImplementation(libs.onnxruntime.jvm)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    // The golden tests read the exported model bundle when it is on this machine.
    systemProperty(
        "morphix.segmentsBundle",
        providers.gradleProperty("morphix.segmentsBundle").orElse(
            "${System.getProperty("user.home")}/Documents/hermes-projects/YT_experiments/model-export/flow-smart-segments-3cat-20261004"
        ).get()
    )
}
