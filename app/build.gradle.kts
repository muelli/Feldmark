// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later

// versionCode is the total number of commits (strictly monotonic, no manual bumps);
// releases are tagged v<versionCode>. As in FreiStil and KabelWacht.
val appVersionCode = try {
    providers.exec {
        commandLine("git", "rev-list", "--count", "HEAD")
        workingDir = rootProject.rootDir
    }.standardOutput.asText.get().trim().toInt()
} catch (e: Exception) {
    // Source tarball without .git
    1
}

val isReleaseTag = try {
    providers.exec {
        commandLine("git", "describe", "--tags", "--exact-match", "HEAD")
        workingDir = rootProject.rootDir
        isIgnoreExitValue = true
    }.result.get().exitValue == 0
} catch (e: Exception) {
    false
}

/** The data files of the client that its commands read on the phone. Not the firmware for the Proxmark. */
abstract class ClientData : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val files: ConfigurableFileCollection
    @get:OutputDirectory abstract val assets: DirectoryProperty
    @get:Inject abstract val system: FileSystemOperations

    @TaskAction
    fun copy() {
        system.sync {
            from(files)
            into(assets.dir("resources"))
            includeEmptyDirs = false
        }
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "io.github.muelli.feldmark"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    // Without it AGP packs the native libraries unstripped.
    ndkVersion = providers.gradleProperty("ndkVersion").get()

    defaultConfig {
        // Immutable once published.
        applicationId = "io.github.muelli.feldmark"
        minSdk = 31
        targetSdk = 36
        versionCode = appVersionCode
        versionName = if (isReleaseTag) appVersionCode.toString() else "$appVersionCode-rc"
        // The client exists for these only, so the app must not install elsewhere.
        ndk { abiFilters += providers.gradleProperty("abis").get().split(",") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The client's key dictionaries as they are. The extras are word lists of 28 MB.
    sourceSets["main"].assets.directories.add("../third_party/proxmark3/client/dictionaries")

    // Generates the per-app language list (Android 13 and later) from the translated resource folders.
    androidResources {
        generateLocaleConfig = true
        ignoreAssetsPatterns += "!extras"
    }

    signingConfigs {
        // Public on purpose: every debug build, from CI or from any computer, installs over the one before.
        // It must never sign anything else.
        getByName("debug") {
            storeFile = file("debug.p12")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            // en-XA and ar-XB test strings and right-to-left layout. Release builds have none.
            isPseudoLocalesEnabled = true
        }
        release {
            // Unsigned on purpose: CI signs (release.yml) and F-Droid compares against that signature.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            vcsInfo { include = false }
        }
    }

    // F-Droid: no Google-encrypted dependency metadata block in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildFeatures {
        compose = true
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions {
        unitTests { isIncludeAndroidResources = true }
    }

    lint {
        abortOnError = true
        // Dependabot reports new versions. Lint must not fail or change with the date.
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable", "OldTargetApi")
        // A partial translation must fail the build, not ship with English gaps.
        error += setOf(
            "MissingTranslation", "ExtraTranslation", "MissingQuantity",
            "UnusedQuantity", "StringFormatInvalid", "StringFormatCount",
        )
    }
}

val clientData = tasks.register<ClientData>("clientData") {
    // The hardnested attack is hopeless without its tables: 38 minutes instead of 16 seconds, and no key.
    // The rest puts names to numbers.
    files.from(
        fileTree("../third_party/proxmark3/client/resources") {
            include("hardnested_tables/*.lz4", "hardnested_bf_bench_data.bin", "**/*.json", "capk.txt")
        },
    )
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(clientData, ClientData::assets) }

// Reproducible builds: the baseline-profile tasks have produced build-dependent bytes in
// assets/dexopt; F-Droid's guidance is to switch them off. reproducible.yml checks the result.
tasks.configureEach {
    if (name.contains("ArtProfile")) enabled = false
}

// Host tests run on the debug variant only: ui-test-manifest is a debug-only dependency,
// so it never reaches a release APK.
tasks.configureEach {
    if (name.startsWith("test") && name.endsWith("ReleaseUnitTest")) enabled = false
}

dependencies {
    implementation(project(":log"))
    implementation(project(":parser"))
    implementation(project(":pm3native"))
    implementation(project(":store"))
    implementation(project(":transport"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)

    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit4)
    testImplementation(libs.truth)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.truth)
    androidTestImplementation(project(":replay"))
}
