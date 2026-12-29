plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.sonicchat"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.sonicchat"
        minSdk = 24
        targetSdk = 34
        versionCode = 10
        versionName = "10.0-Pro"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.activity:activity:1.8.2")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    // Native Fingerprint & Face ID Biometric API
    implementation("androidx.biometric:biometric:1.1.0")
}