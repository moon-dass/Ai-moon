plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.moon.ai"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.moon.ai"
        minSdk = 26
        targetSdk = 30
        versionCode = 3
        versionName = "3.0"
        buildConfigField("String", "DEFAULT_KEY", "\"${System.getenv("MOON_KEY") ?: ""}\"")
    }
    buildFeatures { buildConfig = true }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
