plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "org.maocide.undeadwallpaper"
    compileSdk = 37

    defaultConfig {
        applicationId = "org.maocide.undeadwallpaper"
        minSdk = 31
        targetSdk = 37
        versionCode = 94
        versionName = "1.5.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Dynamically compute the size of the default asset to prevent manual mismatch errors
        val defaultAssetFile = file("src/main/res/raw/zombillie_default.mp4")
        require(defaultAssetFile.isFile && defaultAssetFile.length() > 0) {
            "Default asset missing or empty: $defaultAssetFile"
        }
        buildConfigField("Long", "DEFAULT_ASSET_SIZE", "${defaultAssetFile.length()}L")
    }

    buildTypes {
        release {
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
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
    packaging {
        resources {
            // kotlinx-coroutines debug-agent probes: only used when a debugger attaches the agent.
            excludes += "DebugProbesKt.bin"
        }
    }
}

dependencies {
    implementation(libs.androidx.media3.exoplayer)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.navigation.fragment.ktx)
    implementation(libs.androidx.navigation.ui.ktx)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.recyclerview)

    constraints {
        // Transitive only (core/appcompat). Held at the version 1.5.3 was soaked with.
        implementation(libs.androidx.collection)
    }

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}