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
        versionCode = 35
        versionName = "7.9.2"
        resValue("string", "monitor_name", "K90 性能悬浮监控")
    }

    testOptions.unitTests.isIncludeAndroidResources = true

    buildTypes {
        debug {
            // Optional separate install when an older debug build has a different signing key.
            val preview = providers.gradleProperty("k100Preview").orNull
            if (preview == "live") {
                applicationIdSuffix = ".k100.live"
                resValue("string", "monitor_name", "K100 实时监控")
            } else if (preview == "thermal") {
                applicationIdSuffix = ".k100.thermal"
                resValue("string", "monitor_name", "K100 温度对照版")
            } else if (preview == "true") {
                applicationIdSuffix = ".k100"
                resValue("string", "monitor_name", "K100 悬浮监控测试版")
            }
        }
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
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("org.json:json:20240303")
}
