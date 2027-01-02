
plugins {
    id("com.android.application") version "8.7.3"
    kotlin("android") version "2.0.21"
    kotlin("plugin.compose") version "2.0.21"
    kotlin("plugin.serialization") version "2.0.21"
}
android {
    namespace = "edu.hbpu.hub"
    compileSdk = 35
    defaultConfig {
        applicationId = "edu.hbpu.hub"
        minSdk = 26
        targetSdk = 35
        versionCode = 129
        versionName = "1.2.1"
        ndk { abiFilters += listOf("arm64-v8a","armeabi-v7a") }
    }
    signingConfigs {
        create("hub") {
            storeFile = rootProject.file("keystore/jiangxia-hub.jks")
            storePassword = "jiangxiahub"
            keyAlias = "jiangxia"
            keyPassword = "jiangxiahub"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("hub") }
        getByName("release") {
            signingConfig = signingConfigs.getByName("hub")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("dev.chrisbanes.haze:haze:1.5.4")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.alipay.sdk:alipaysdk-android:15.8.42")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation("junit:junit:4.13.2")
}
