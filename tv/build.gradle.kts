plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "ru.kheynov.vrubay"
    compileSdk = 37
    defaultConfig {
        applicationId = "ru.kheynov.vrubay"
        minSdk = 26
        targetSdk = 37
        versionCode = 5
        versionName = "2.0.0"
    }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        create("benchmark") {
            initWith(getByName("release"))
            // Keep the installed app's identity and data when switching from debug.
            signingConfig = signingConfigs.getByName("debug")
            isProfileable = true
            matchingFallbacks += "release"
        }
        if (providers.gradleProperty("recordProfile").isPresent) {
            // Capture ART rules against original names, before R8 rewrites them.
            create("record") {
                initWith(getByName("benchmark"))
                isMinifyEnabled = false
                isShrinkResources = false
            }
        }
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":protocol"))
    implementation(libs.okhttp)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    testImplementation(libs.kotlinx.coroutines.test)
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
