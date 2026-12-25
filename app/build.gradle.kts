plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

// Set by the release workflow (.github/workflows/release.yml). Local builds use the defaults.
val ciVersionCode = providers.environmentVariable("VERSION_CODE").orNull?.toInt()
val releaseKeystore = providers.environmentVariable("KEYSTORE_FILE").orNull
// Set by the phone test workflow (.github/workflows/phone-test.yml) from the DEBUG_KEYSTORE_BASE64 secret,
// so its builds share the developer's debug key: Google sign-in works and they install over local debug builds.
val debugKeystore = providers.environmentVariable("DEBUG_KEYSTORE_FILE").orNull

android {
    namespace = "io.github.cwripley1.chadhello"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "io.github.cwripley1.chadhello"
        minSdk = 25 // Plaid needs it.
        targetSdk = 37
        versionCode = ciVersionCode ?: 1
        versionName = "1.0.${ciVersionCode ?: 0}"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (debugKeystore != null) {
            // Keeps the standard debug store password, key alias and key password.
            getByName("debug") {
                storeFile = file(debugKeystore)
            }
        }
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("KEYSTORE_PASSWORD").get()
                keyAlias = "chadhello"
                keyPassword = storePassword
            }
        }
    }

    buildTypes {
        debug {
            // Lets test builds sit beside the released app on the same phone.
            applicationIdSuffix = ".debug"
        }
        release {
            // Null without a keystore, which leaves the APK unsigned.
            signingConfig = signingConfigs.findByName("release")
            // Shrinking crashed 1.0.3 at launch (IllegalAccessError in a Kotlin class), so it stays off.
            optimization {
                enable = false
            }
        }
        // The release build under its own app ID, for checking on the phone before a push.
        create("staging") {
            initWith(getByName("release"))
            applicationIdSuffix = ".staging"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    // Screen tests run on the computer with Robolectric, so they need the app's resources.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric downloads Android itself while tests run. Use the same mirror as settings.gradle.kts.
        unitTests.all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/") }
    }
}

// Screenshot tests save and compare their pictures here, so pull requests show the before and after.
roborazzi {
    outputDir.set(file("src/test/screenshots"))
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services) // Lets Android 13 and older sign in.
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.google.id)
    implementation(libs.plaid.link)
    testImplementation(libs.junit)
    testImplementation(libs.json) // Android only stubs org.json in local tests
    // Screen tests: Compose screens on Robolectric, without a phone (app/README.md).
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi) // Screenshot tests (app/README.md)
    testImplementation(libs.roborazzi.compose)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}