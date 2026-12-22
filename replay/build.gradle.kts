// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
// A recorded Proxmark for tests. No app variant depends on it, only test code does.
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

application {
    mainClass = "io.github.muelli.feldmark.replay.MainKt"
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":log"))
    testImplementation(libs.junit4)
    testImplementation(libs.truth)
}
