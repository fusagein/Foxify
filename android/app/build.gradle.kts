plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.foxify.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.foxify.android"
        // 26 is the floor for java.time and java.util.Base64 without desugaring: the
        // usage meter and the Firefox Accounts client both rely on them.
        minSdk = 26
        targetSdk = 35
        versionCode = 4100
        versionName = "4.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // Signed with the throwaway key from CI, so the APK installs without a
            // keystore of your own. See android/README.md.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    /*
     * Two flavours, one difference: which libbox native library is packed.
     *
     * The published JitPack artefact stops at 1.14.2, whose http outbound is HTTP/1.1
     * CONNECT only. The Foxify core — the build the working Windows client bundles — is
     * not published anywhere; CI builds it from the source archive attached to the
     * `core-v1` release and drops the AAR in app/libs-foxify.
     *
     * Both flavours are built and both APKs are published, because which one Mozilla's
     * edge accepts on a given device is a fact to be measured, not a belief. The app
     * itself probes its core at runtime (CoreCapabilities) and builds the matching
     * document, so a mismatch cannot ship as a silent "protected but empty".
     */
    flavorDimensions += "core"
    productFlavors {
        create("play") {
            dimension = "core"
            // Published libbox; packed from app/libs as before.
            versionNameSuffix = "-play"
        }
        create("foxifyCore") {
            dimension = "core"
            // The Windows core, built by CI from the attached source archive.
            versionNameSuffix = "-foxify"
            applicationIdSuffix = ""
        }
    }

    // sing-box ships four ABIs. Splitting keeps each APK near 30 MB instead of 118 MB;
    // arm64-v8a is what every phone since 2017 uses, the other two are for emulators and
    // old devices.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    /*
     * Each flavour packs exactly one AAR, from its own directory. Keeping them apart is
     * deliberate: two libbox.aar files on one classpath would be resolved by Gradle's
     * ordering, i.e. by luck, and the app would report a core it is not running.
     */
    sourceSets {
        getByName("play") { jniLibs.srcDirs("libs") }
        getByName("foxifyCore") { jniLibs.srcDirs("libs-foxify") }
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
        jniLibs.useLegacyPackaging = false
    }

}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    // One libbox per flavour, never both: see the flavorDimensions comment above.
    "playImplementation"(files("libs/libbox.aar"))
    "foxifyCoreImplementation"(files("libs-foxify/libbox.aar"))
    debugImplementation(libs.androidx.compose.ui.tooling)
}

/**
 * ProGuard keeps the gomobile bridge alive; see app/proguard-rules.pro.
 */
