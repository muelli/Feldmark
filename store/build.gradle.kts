// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
// Cards, dumps and key dictionaries as plain files. No Android, so the tests run on the host.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":log"))
    api(project(":parser"))
    testImplementation(libs.junit4)
    testImplementation(libs.truth)
}
