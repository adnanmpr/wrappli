plugins {
    alias(libs.plugins.android.application)
}

android {
    // Android 13+ lists the app's languages in its per-app language setting.
    androidResources { generateLocaleConfig = true }
    // Class names live under this namespace and are never rewritten.
    namespace = "net.wzmn.wrappli.shell"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        // Placeholder package. The on-device engine rewrites every manifest value that starts
        // with it, so it must not be a prefix of the namespace above.
        applicationId = "net.wzmn.wrappli.template"
        // Android 9. What it lacks is behind version checks (lint, NewApi, finds a missing one).
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "1"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Left unsigned: the manager re-signs each generated app on the device.
            signingConfig = null
            vcsInfo.include = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(project(":webmanifest"))
    // Android's standard pull-to-refresh; the only AndroidX piece in the template.
    implementation(libs.swiperefresh)
    // Client hints (navigator.userAgentData, Sec-CH-UA): the "Android WebView" brand -> Chromium.
    implementation(libs.webkit)
}
