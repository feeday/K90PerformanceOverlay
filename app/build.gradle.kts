plugins {
    id("com.android.application")
}

android {
    namespace = "com.ppt.k90monitor"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ppt.k90monitor"
        minSdk = 26
        targetSdk = 36
        versionCode = 25
        versionName = "7.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
