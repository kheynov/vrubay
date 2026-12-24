plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)

dependencies {
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test.core)
}

tasks.processTestResources { from("examples.json") }

tasks.register<JavaExec>("generateTypes") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.kheynov.vrubay.protocol.GenerateTypesKt")
}

tasks.test { inputs.file("../web/src/domain/protocol.ts") }
