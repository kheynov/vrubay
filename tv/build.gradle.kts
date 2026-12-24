import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Only the public origin belongs in the TV app. A command-line override wins.
val partyUrl = (providers.gradleProperty("partyUrl").orNull
    ?: rootProject.file(".env").takeIf { it.isFile }?.useLines { lines ->
        lines.firstOrNull { it.startsWith("VRUBAY_ORIGIN=") }?.substringAfter('=')
    }
    ?: "https://music.example.com").trim().trim('"', '\'').trimEnd('/')
run {
    val uri = URI(partyUrl)
    require(uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
        uri.query == null && uri.fragment == null && uri.path in listOf("", "/")) {
        "partyUrl: expected HTTPS origin without credentials, path or query"
    }
}


android {
    namespace = "ru.kheynov.vrubay"
    compileSdk = 37
    defaultConfig {
        applicationId = "ru.kheynov.vrubay"
        minSdk = 26
        targetSdk = 37
        versionCode = 4
        versionName = "0.4.0"
        buildConfigField("String", "PARTY_URL", "\"$partyUrl\"")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.okhttp)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.zxing.core)

    testImplementation(libs.kotlin.test.junit)
}

// JVM integration test exercises the same OkHttp code as the APK against the real JAR.
tasks.withType<Test>().configureEach {
    dependsOn(":backend:fatJar")
    val server = rootProject.file("backend/build/libs/vrubay.jar")
    inputs.file(server)
    systemProperty("vrubay.jar", server.absolutePath)
}
