plugins {
    id("com.android.application") version "8.7.3"
}
android {
    namespace = "edu.fjjxu.hub.diag"
    compileSdk = 35
    defaultConfig {
        applicationId = "edu.fjjxu.hub.diag"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
        getByName("release") { signingConfig = signingConfigs.getByName("hub") }
    }
}
dependencies {
    compileOnly(files("libs/xposed-api-82.jar"))
}
