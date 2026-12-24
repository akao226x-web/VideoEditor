plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.videoeditor"
    compileSdk = 36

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
    implementation("com.google.android.material:material:1.13.0")
    implementation("com.google.android.filament:filament-android:1.56.0")
    implementation("com.google.android.filament:filamat-android:1.56.0")
    implementation("com.google.android.filament:gltfio-android:1.56.0")
    // Cuts a person out of the picture, on the phone itself
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    implementation("com.google.android.gms:play-services-tasks:18.2.0")
    implementation("com.github.adaptech-cz.Tesseract4Android:tesseract4android:4.7.0")
}
