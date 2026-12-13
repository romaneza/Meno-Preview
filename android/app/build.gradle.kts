plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.menopreview.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.menopreview.app"
        minSdk = 30          // Android 11
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Release builds are signed with the debug key so the APK can be installed directly.
            // Replace with your own signingConfig before publishing anywhere.
            signingConfig = signingConfigs.getByName("debug")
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

// No AndroidX / third-party libraries: the app only uses the Android framework.
dependencies {
    testImplementation("junit:junit:4.13.2")
}
