plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.salych.playback"
    compileSdk = 35
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = "com.salych.playback"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.2"
        buildConfigField("int", "MAX_SONGS", "0")   // 0 — без ограничения
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        externalNativeBuild { cmake { cppFlags += "-std=c++17"; arguments += "-DANDROID_STL=c++_shared" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    buildFeatures { compose = true; buildConfig = true }

    // Две версии из одного кода: full — Playback Live, trial — Playback Live TRY (до 5 песен, без срока).
    // У каждой свой applicationId — можно ставить рядом.
    flavorDimensions += "edition"
    productFlavors {
        create("full") {
            dimension = "edition"
            resValue("string", "app_name", "Playback Live")
        }
        create("trial") {
            dimension = "edition"
            applicationIdSuffix = ".trial"
            versionNameSuffix = "-try"
            buildConfigField("int", "MAX_SONGS", "5")
            resValue("string", "app_name", "Playback Live TRY")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.5")
}
