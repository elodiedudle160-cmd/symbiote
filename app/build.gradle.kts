plugins {
    id("com.android.application")
}

android {
    namespace = "com.sym.overlay"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sym.overlay"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }

    signingConfigs {
        if (rootProject.file("sym.jks").exists()) {
            create("fixed") {
                storeFile = rootProject.file("sym.jks")
                storePassword = "symdev123"
                keyAlias = "sym"
                keyPassword = "symdev123"
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (rootProject.file("sym.jks").exists()) {
                signingConfig = signingConfigs.getByName("fixed")
            }
        }
        getByName("release") {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        encoding = "UTF-8"
    }
}
