<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Development

The app embeds the unchanged [RRG client](https://github.com/RfidResearchGroup/proxmark3) and puts a touch interface on top. See the [architecture](ARCHITECTURE.md), the [findings](FINDINGS.md) that led to it, and the [references](../REFERENCES.md).

## Building

```bash
scripts/setup.sh              # once after cloning: git hooks and submodules
```
```bash
./gradlew assembleRelease     # what F-Droid builds (unsigned)
```
```bash
scripts/ci-local.sh           # what CI runs: build, tests, lint, licence scan
```
```bash
scripts/emulator-test.sh      # tests on an emulator; logcat and screenshot in build/emulator/
```

JDK 21, Android SDK with compile SDK 37.1, NDK 27.2.12479018 and CMake 3.22.1. The app runs on Android 12 (API 31) and later.

All debug builds are signed with `app/debug.p12`, so each installs over the one before. The key and its password are public: anyone can sign with it. It signs debug builds and nothing else. Install a debug build only from someone you trust. Releases and the F-Droid builds have their own key.

## Versioning and releasing

`versionCode` is the total number of commits (`git rev-list --count HEAD`). Untagged builds are named `<code>-rc`; tagged builds `<code>`.

Every commit on `main` goes to the project's own F-Droid repository as `-rc`, and F-Droid does not install those on its own. Releases go there too, and later to f-droid.org. There is no release yet, see [releasing](RELEASING.md).

## Continuous integration

- [`ci.yml`](../.github/workflows/ci.yml): commit hygiene, build, unit tests, lint, dependency licence scan.
- [`instrumented.yml`](../.github/workflows/instrumented.yml): tests on an emulator.
- [`reproducible.yml`](../.github/workflows/reproducible.yml): two independent builds must be byte-identical.
- [`reuse.yml`](../.github/workflows/reuse.yml): REUSE compliance.
- [`codeql.yml`](../.github/workflows/codeql.yml): code scanning.
- [`refresh-verification-metadata.yml`](../.github/workflows/refresh-verification-metadata.yml): regenerates `gradle/verification-metadata.xml` by hand; [`dependabot-verification-metadata.yml`](../.github/workflows/dependabot-verification-metadata.yml) does it on Dependabot pull requests.
- [`publish-fdroid.yml`](../.github/workflows/publish-fdroid.yml): puts every commit on `main` and every release into the F-Droid repository; [`pages.yml`](../.github/workflows/pages.yml) serves it.
- By hand only: [`bootstrap-signing.yml`](../.github/workflows/bootstrap-signing.yml), [`cut-release.yml`](../.github/workflows/cut-release.yml), [`transparency-monitor.yml`](../.github/workflows/transparency-monitor.yml).
- Store screenshots, by hand on a branch: [`screenshots.yml`](../.github/workflows/screenshots.yml).
- Stub: [`upstream-rrg.yml`](../.github/workflows/upstream-rrg.yml).

## More

- [Tests with a real Proxmark 5](HARDWARE.md)
- [Reproducible builds](REPRODUCIBLE.md) and [binary transparency](TRANSPARENCY.md)
