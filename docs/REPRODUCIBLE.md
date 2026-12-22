<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Verifying a reproducible build

The release build is byte-for-byte reproducible: the same tagged source and
toolchain give an identical APK, apart from the signature. Adapted from KabelWacht.

## Toolchain

- JDK 21 (Temurin)
- Android SDK, compile SDK 37.1, target SDK 36
- NDK 27.2.12479018 and CMake 3.22.1 (`gradle.properties`)
- Gradle via the committed wrapper

## Steps

1. Get the published signed APK, `feldmark-<versionCode>.apk`, from the
   [F-Droid repository](https://muelli.github.io/Feldmark/) or the GitHub Release.
2. Check out the matching tag.:
   ```bash
   git clone https://github.com/muelli/Feldmark
   cd Feldmark
   git checkout v<versionCode>
   git submodule update --init
   ```
3. Build:
   ```bash
   ./gradlew clean :app:assembleRelease
   # app/build/outputs/apk/release/app-release-unsigned.apk
   ```
4. Compare, ignoring the signature, with [apksigcopier](https://github.com/obfusk/apksigcopier):
   ```bash
   pip install apksigcopier
   apksigcopier compare feldmark-<versionCode>.apk --unsigned app/build/outputs/apk/release/app-release-unsigned.apk
   ```
   Exit code 0 means the published binary matches the source.

## Native code

The client writes its git description and build time into the library. `pm3native/src/main/cpp/CMakeLists.txt` replaces both with the pinned commit and its date, maps the build folder out of the binaries, and sets no build id.

## CI

[`reproducible.yml`](../.github/workflows/reproducible.yml) builds the release APK twice from two
independent checkouts on every push, pull request and tag, and fails unless
the results are byte-identical.
