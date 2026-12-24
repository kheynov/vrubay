plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
application { mainClass.set("ru.kheynov.vrubay.server.MainKt") }

dependencies {
    implementation(project(":core"))
    implementation(project(":protocol"))
    implementation(libs.bundles.ktor.server)
    implementation(libs.sqlite.jdbc)
    runtimeOnly(libs.slf4j.simple)

    testImplementation(libs.kotlin.test.core)
}

val web = rootProject.layout.projectDirectory.dir("web")
val installWeb = tasks.register<Exec>("installWeb") {
    workingDir(web)
    inputs.files(web.file("package.json"), web.file("package-lock.json"))
    outputs.dir(web.dir("node_modules"))
    commandLine("/usr/bin/env", "npm", "ci", "--no-audit", "--no-fund")
}

val buildWeb = tasks.register<Exec>("buildWeb") {
    dependsOn(installWeb)
    workingDir(web)
    inputs.files(web.file("package.json"), web.file("package-lock.json"), web.file("tsconfig.json"), web.file("index.html"))
    inputs.files(web.dir("src"), web.dir("public"), web.dir("tests"), web.dir("scripts"))
    outputs.dir(web.dir("dist"))
    commandLine("/usr/bin/env", "npm", "run", "build")
}

val runtime = configurations.runtimeClasspath
tasks.register<Jar>("fatJar") {
    group = "build"
    description = "Build the standalone Vrubay server with its bundled PWA"
    archiveFileName.set("vrubay.jar")
    manifest.attributes("Main-Class" to application.mainClass.get(), "Multi-Release" to "true")
    from(sourceSets.main.get().output)
    from(buildWeb) { into("public") }
    dependsOn(runtime)
    from(runtime.map { files -> files.map { if (it.isDirectory) it else zipTree(it) } }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/INDEX.LIST", "**/module-info.class")
        exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
        filesMatching(listOf("META-INF/io.netty.versions.properties", "META-INF/LICENSE.txt")) {
            duplicatesStrategy = DuplicatesStrategy.EXCLUDE
        }
    }
    // Never silently drop a new duplicate class or ServiceLoader descriptor.
    duplicatesStrategy = DuplicatesStrategy.FAIL
}
