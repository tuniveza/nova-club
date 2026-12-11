import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Private settings live in local.properties, which git ignores (see README):
//   novaclub.googleCalendarApiKey=YOUR_KEY
//   novaclub.terminalKey=THE_SAME_AS_CLUB_TERMINAL_KEY_ON_NOVA_BOT   (live Tap to Pay, release builds only)
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val googleCalendarApiKey: String = localProperties.getProperty("novaclub.googleCalendarApiKey", "")
val terminalKey: String = localProperties.getProperty("novaclub.terminalKey", "")
// The release signing key, if there is one: keystore.properties (git ignores it) with
//   storeFile=/path/to/novaclub.jks  storePassword=…  keyAlias=…  keyPassword=…
// Without it, release builds are signed with the debug key: fine to install on your own phone, not for the Play Store.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "uk.co.novacane.novaclub"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "uk.co.novacane.novaclub"
        minSdk = 26   // Stripe Terminal needs Android 8 (Tap to Pay itself needs Android 13, checked when it starts)
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "GOOGLE_CALENDAR_API_KEY", "\"$googleCalendarApiKey\"")
        buildConfigField("String", "TERMINAL_KEY", "\"$terminalKey\"")
    }

    signingConfigs {
        if (keystoreProperties.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // The debug build installs alongside the real one, as "Nova Club Test" (test-mode Tap to Pay)
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.stripe.terminal.core)
    implementation(libs.stripe.terminal.taptopay)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(platform("androidx.compose:compose-bom:2025.09.00")) // or whatever BOM you already have
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core") // ← add this
}