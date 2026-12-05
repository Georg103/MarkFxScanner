plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.markfx.scanner"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.markfx.scanner"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "1.0.5"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
