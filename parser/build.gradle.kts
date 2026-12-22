// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
// Reads the client's output. No Android, so the golden tests run on the host.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation(libs.junit4)
    testImplementation(libs.truth)
}

// The golden files must come from the client that the app contains.
tasks.test {
    val pinned = providers.exec {
        commandLine("git", "rev-parse", ":third_party/proxmark3")
        workingDir = rootProject.rootDir
    }.standardOutput.asText.get().trim()
    systemProperty("feldmark.client", pinned)
}
