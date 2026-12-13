import java.util.Base64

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
        /*
         * Android only installs an APK over an existing one when the versionCode is not
         * lower and the signature matches. CI overrides this from the run number
         * (-PversionCode=...) so every published build is an *update*, never a
         * replace-and-reinstall.
         */
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 4100
        versionName = (project.findProperty("versionName") as String?) ?: "4.1.0"
    }

    /*
     * A stable signing key is what makes "update" possible at all.
     *
     * Two keys are used, in this order:
     *
     *  1. the repository secrets FOXIFY_KEYSTORE (base64), FOXIFY_KEYSTORE_PASSWORD,
     *     FOXIFY_KEY_ALIAS, FOXIFY_KEY_PASSWORD — one key, unchanged across builds, so an
     *     APK always installs over the previous one;
     *  2. nothing set: the debug key, which is fine for a first install and useless for
     *     updates (a new key is generated per CI run).
     *
     * Version 4.1.0 was published with the debug key, so moving to a secret key is a
     * one-time uninstall. Everything after that updates in place.
     */
    signingConfigs {
        create("stable") {
            val store = System.getenv("FOXIFY_KEYSTORE")
            if (!store.isNullOrBlank()) {
                val file = layout.buildDirectory.file("foxify-keystore.jks").get().asFile
                file.parentFile.mkdirs()
                file.writeBytes(Base64.getDecoder().decode(store))
                storeFile = file
                storePassword = System.getenv("FOXIFY_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("FOXIFY_KEY_ALIAS")
                keyPassword = System.getenv("FOXIFY_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // The stable key when the repository has one, the throwaway debug key
            // otherwise. See android/README.md.
            signingConfig = if (!System.getenv("FOXIFY_KEYSTORE").isNullOrBlank()) {
                signingConfigs.getByName("stable")
            } else {
                signingConfigs.getByName("debug")
            }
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
            /*
             * arm64-v8a covers every phone from about 2017 on; x86_64 is the emulator.
             * armeabi-v7a is deliberately absent: the Foxify core does not bind for
             * 32-bit ARM (gomobile fails compiling ./gobind), and publishing a 32-bit
             * APK that cannot be built or tested would be worse than saying so.
             */
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    /*
     * Gradle names ABI splits after whichever is "closest": with arm64-v8a and x86_64
     * defined, an arm64 build is called playArm64 and an x86_64 build is called
     * playX8664 — never "arm64-v8a". So each variant gets a fixed output name here,
     * while the ABI is still known from the variant's own filter. The release step then
     * has nothing to guess, and a missing APK stays missing instead of being renamed
     * into the wrong file.
     */
    applicationVariants.all {
        val variantFlavour = flavorName
        val variantVersion = versionName
        outputs.all {
            // `filters` belongs to the output, not to the variant: the ABI split puts
            // exactly one ABI filter here, and that identifier is the directory name
            // Gradle itself uses (arm64-v8a, x86_64).
            // `filters` is a list of (type, identifier) pairs here; the type is the
            // literal "ABI" that ABI splits write.
            val outputAbi = filters.firstOrNull { it.first == "ABI" }?.second ?: "universal"
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl)
                .outputFileName = "Foxify-$variantVersion-$variantFlavour-$outputAbi.apk"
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
