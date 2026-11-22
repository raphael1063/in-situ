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
    buildTypes {
        release {
            // Shrink and obfuscate like a store build. Signed with the debug key only so it can be installed for
            // testing; a store upload needs the real upload key.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
        // Test build for hackathon judges: release code (shrunk), App Check debug provider with a pre-registered
        // debug token so cloud features work on a sideloaded APK. The token comes from a local Gradle property
        // (inSituJudgeAppCheckToken in ~/.gradle/gradle.properties), never from the repository.
        create("judge") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("String", "JUDGE_APPCHECK_TOKEN", "\"" + (project.findProperty("inSituJudgeAppCheckToken") ?: "") + "\"")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    // Firebase BoM 35.2.0 (latest on Google Maven, 2026-11-18): firebase-ai 18.2.0, firebase-appcheck* 20.1.0.
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-ai")
    // App Check (firebase.google.com/docs/ai-logic/app-check): debug provider only in debug builds,
    // Play Integrity only in release builds, so the debug provider never ships.
    implementation("com.google.firebase:firebase-appcheck")
    debugImplementation("com.google.firebase:firebase-appcheck-debug")
    releaseImplementation("com.google.firebase:firebase-appcheck-playintegrity")
    "judgeImplementation"("com.google.firebase:firebase-appcheck-debug")
    // The on-device SDK is not in the Firebase BoM yet, so its version is pinned directly
    // (firebase.google.com/docs/ai-logic/hybrid/android/get-started).
    implementation("com.google.firebase:firebase-ai-ondevice:16.0.0-beta08")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    // CameraX: Preview + ImageCapture + ImageAnalysis (no video).
    val camerax = "1.6.2"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    // ID board text: ML Kit Text Recognition with the model bundled in the APK, so it works offline from first launch.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
