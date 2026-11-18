plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}
android {
    namespace = "com.lrlr.digphotocheck"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.lrlr.digphotocheck"
        minSdk = 26 // firebase-ai-ondevice requires 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    // Firebase AI Logic + hybrid on-device (versions per firebase.google.com/docs/ai-logic/hybrid/android/get-started, 2026-11-18).
    // The on-device SDK is not in the Firebase BoM yet, so versions are pinned directly.
    implementation("com.google.firebase:firebase-ai:18.2.0")
    implementation("com.google.firebase:firebase-ai-ondevice:16.0.0-beta08")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
}
