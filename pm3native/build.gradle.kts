// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
// The RRG client as a native library, built from the pinned submodules, and its Kotlin interface.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.muelli.feldmark.pm3"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    ndkVersion = providers.gradleProperty("ndkVersion").get()

    defaultConfig {
        minSdk = 31
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += providers.gradleProperty("abis").get().split(",")
        }
        externalNativeBuild {
            cmake {
                targets("feldmark_pm3")
                arguments("-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = providers.gradleProperty("cmakeVersion").get()
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation(project(":log"))

    testImplementation(libs.junit4)
    testImplementation(libs.truth)
}
