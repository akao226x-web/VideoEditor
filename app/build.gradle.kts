plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.videoeditor"
    compileSdk = 36

    buildTypes {
        debug {
            // Optimised code: the render engine runs much faster than the debuggable build
            isDebuggable = false
        }
    }

    defaultConfig {
        applicationId = "com.example.videoeditor"
        minSdk = 29
        targetSdk = 36
        versionCode = 89
        versionName = "89.0"
        // One universal APK: 32-bit ARM (older and Go phones) and 64-bit ARM (modern phones).
        // x86 chips are left out to keep the file small.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    val media3 = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.appcompat:appcompat:1.7.1")
    // Photos for the 3D scan: the camera preview and capture
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    // Feature matching and camera geometry for the 3D scan (used by the reconstruction stages)
    implementation("org.opencv:opencv:4.10.0")
    implementation("com.google.android.material:material:1.13.0")
    // Cuts a person out of the picture, on the phone itself
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    implementation("com.google.android.gms:play-services-tasks:18.2.0")
    implementation("com.github.adaptech-cz.Tesseract4Android:tesseract4android:4.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
}

