plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
    id("com.google.firebase.crashlytics")
}

android {
    // Package names stay "com.focuslockapp.myapplication" after the omaLOCK rebrand:
    // changing applicationId would make this a new app on Google Play.
    namespace = "com.focuslockapp.myapplication"

    // STABLE SDK VERSION (Android 16)
    compileSdk = 36

    defaultConfig {
        applicationId = "com.focuslockapp.myapplication"
        minSdk = 24
        targetSdk = 36
        versionCode = 25
        versionName = "2.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // R8: shrink + obfuscate + optimize. Required by Play's "DEX code optimization"
            // check (obfuscation was 0%). Libraries ship their own keep rules.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    testOptions {
        // Plain JVM unit tests touch android.util.Log via FocusState helpers; return defaults.
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.recyclerview)

    // Self-healing watchdog + on-device daily reminder (survive reboots and app-sleep)
    implementation(libs.androidx.work.runtime.ktx)

    // Coroutines (for background tasks)
    implementation(libs.kotlinx.coroutines.android)

    // AdMob + Google consent (UMP) for EEA/UK users
    implementation(libs.play.services.ads)
    implementation(libs.ump)

    // Google Play in-app review card (ReviewPrompt)
    implementation(libs.play.review)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.crashlytics)
    implementation(libs.firebase.messaging) // backup reminder channel via FCM topic

    // Gemini via Firebase AI Logic (no API key in the app) + App Check
    implementation(libs.firebase.ai)
    implementation(libs.firebase.config) // Remote Config: coach model name, thinking level, timeout
    implementation(libs.kotlinx.serialization.json) // reads function-call args
    implementation(libs.firebase.appcheck.playintegrity)
    debugImplementation(libs.firebase.appcheck.debug)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
