plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.tellora.android"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.tellora.android"
        minSdk = 29
        targetSdk = 37
        versionCode = 29
        versionName = "2.1.10"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing. The keystore and passwords live outside the repo, in
    // ~/.gradle/gradle.properties (TELLORA_KEYSTORE, ..._STORE_PASSWORD,
    // ..._KEY_ALIAS, ..._KEY_PASSWORD). Keep the keystore safe: updates for
    // friends must be signed with the same key.
    signingConfigs {
        create("release") {
            val keystore = providers.gradleProperty("TELLORA_KEYSTORE").orNull
            if (keystore != null) {
                storeFile = file(keystore)
                storePassword = providers.gradleProperty("TELLORA_STORE_PASSWORD").orNull
                keyAlias = providers.gradleProperty("TELLORA_KEY_ALIAS").orNull
                keyPassword = providers.gradleProperty("TELLORA_KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            // R8 shrinks and optimizes the release build (smaller, faster app).
            // Keep rules for reflection-based code are in proguard-rules.pro.
            optimization {
                enable = true
                keepRules {
                    files.add(file("proguard-rules.pro"))
                }
            }
            if (providers.gradleProperty("TELLORA_KEYSTORE").isPresent) {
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

// Name the APKs after the app and version: Tellora-2.1.10-release.apk
// instead of app-release.apk (debug builds: Tellora-2.1.10-debug.apk).
base {
    archivesName = "Tellora-${android.defaultConfig.versionName}"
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
    // Real org.json for JVM unit tests (android.jar only has stubs).
    testImplementation("org.json:json:20250517")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}