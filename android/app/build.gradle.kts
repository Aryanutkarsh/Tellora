plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.notifybridge.android"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.notifybridge.android"
        minSdk = 29
        targetSdk = 37
        versionCode = 11
        versionName = "1.0.10"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing. The keystore and passwords live outside the repo, in
    // ~/.gradle/gradle.properties (NOTIFYBRIDGE_KEYSTORE, ..._STORE_PASSWORD,
    // ..._KEY_ALIAS, ..._KEY_PASSWORD). Keep the keystore safe: updates for
    // friends must be signed with the same key.
    signingConfigs {
        create("release") {
            val keystore = providers.gradleProperty("NOTIFYBRIDGE_KEYSTORE").orNull
            if (keystore != null) {
                storeFile = file(keystore)
                storePassword = providers.gradleProperty("NOTIFYBRIDGE_STORE_PASSWORD").orNull
                keyAlias = providers.gradleProperty("NOTIFYBRIDGE_KEY_ALIAS").orNull
                keyPassword = providers.gradleProperty("NOTIFYBRIDGE_KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            // No code shrinking: release builds can't be tested on the dev
            // phone without wiping its pairing, so avoid optimizer surprises.
            optimization {
                enable = false
            }
            if (providers.gradleProperty("NOTIFYBRIDGE_KEYSTORE").isPresent) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    // Kotlin Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Ktor WebSocket client (the Mac hosts the server)
    implementation("io.ktor:ktor-client-core:3.3.3")
    implementation("io.ktor:ktor-client-cio:3.3.3")
    implementation("io.ktor:ktor-client-websockets:3.3.3")
    // QR code scanning for pairing (Google code scanner; no camera permission needed)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // The code scanner pulls in an old androidx.fragment; activity-result APIs need >= 1.3.
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}