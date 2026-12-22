plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.yasincarplay.dashboard"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.yasincarplay.dashboard"
        minSdk = 28
        targetSdk = 36
        versionCode = 2
        versionName = "0.2-test"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // Unofficial Android Auto SDK. Not committed: the build workflow downloads it (see README).
    implementation(files("libs/aauto.aar"))
    // Libraries the SDK classes reference.
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.cardview:cardview:1.0.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
}
