// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
// The ways to a Proxmark that need Android: BLE, and the local socket to the client.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.muelli.feldmark.transport"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig { minSdk = 31 }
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
