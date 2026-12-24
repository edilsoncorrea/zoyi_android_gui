plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.kotlin)
    alias(libs.plugins.compose)
}

android {
    namespace = "app.zoyi.scope"
    compileSdk = 35
    ndkVersion = "30.0.16138531"
    defaultConfig {
        applicationId = "app.zoyi.scope"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "4.1.2" }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    androidResources { generateLocaleConfig = true }
    testOptions.unitTests.all {
        // ZOYI_SIM=host:port runs the tests that talk to a simulator.
        it.environment("ZOYI_SIM", System.getenv("ZOYI_SIM") ?: "")
        it.outputs.upToDateWhen { false }
        it.testLogging { events("passed", "failed", "skipped"); showStandardStreams = true
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.coroutines)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
}
