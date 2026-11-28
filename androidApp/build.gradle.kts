plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

// `-PsideBySide` builds an app with its own id and name ("Hermes Voice KMP"), so it can be
// installed next to an existing build without touching that one's data.
val sideBySide = providers.gradleProperty("sideBySide").isPresent
val betaBuild = providers.gradleProperty("betaBuild").orNull?.toInt()

android {
    // Same application id as the Flutter build, so an update keeps the downloaded models.
    namespace = "dev.hermesvoice.hermes_voice_proxy"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()

    defaultConfig {
        applicationId = "dev.hermesvoice.hermes_voice_proxy"
        // The Transcription SDK library (Gemma on LiteRT-LM) needs Android 12.
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        versionCode = betaBuild ?: 2
        versionName = if (betaBuild != null) "0.0.1" else "2.0.0"
        if (sideBySide) applicationIdSuffix = ".kmp"
        manifestPlaceholders["appLabel"] = if (sideBySide) "Hermes Voice KMP" else "Hermes Voice"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    packaging {
        jniLibs {
            // LiteRT opens its GPU accelerator by path from the extracted native library folder.
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    buildTypes {
        release {
            if (betaBuild != null) {
                applicationIdSuffix = ".beta"
                manifestPlaceholders["appLabel"] = "Hermes Voice Beta"
                // The release job signs this APK with the persistent beta key after tests pass.
                signingConfig = null
            } else {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)
    // Transcription SDK (see libs/README.md); :shared compiles against it, this module ships it.
    implementation(files("libs/sbr-transcriber-litert-lm-release.aar"))
}
