plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "th.fakegps"
    compileSdk = 35

    defaultConfig {
        applicationId = "th.fakegps"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    // ใช้กุญแจเซ็นตัวเดียวกันทุก build เพื่อให้ติดตั้งอัปเดตทับของเดิมได้ (ไม่ต้องถอนก่อน)
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // แผนที่ OpenStreetMap (ฟรี ไม่ต้องใช้ API key)
    implementation("org.osmdroid:osmdroid-android:6.1.20")
}
