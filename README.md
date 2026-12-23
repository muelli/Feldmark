<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Feldmark

Free Software Android app that drives a Proxmark 5 (PM5) in the field over Bluetooth LE, Wi-Fi and USB, with taps instead of typed commands. It embeds the unchanged [RRG client](https://github.com/RfidResearchGroup/proxmark3) and puts a touch interface on top.

**Early development. There is no usable release yet.** Unofficial; not affiliated with the Proxmark or RRG projects.

For authorised security testing and your own cards.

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

## Versioning and releasing

`versionCode` is the total number of commits (`git rev-list --count HEAD`). Untagged builds are named `<code>-rc`; tagged builds `<code>`.

Every commit on `main` goes to the project's own F-Droid repository as `-rc`, and F-Droid does not install those on its own. Releases go there too, and later to f-droid.org. There is no release yet, see [releasing](docs/RELEASING.md).

## Continuous integration

- [`ci.yml`](.github/workflows/ci.yml): commit hygiene, build, unit tests, lint, dependency licence scan.
- [`instrumented.yml`](.github/workflows/instrumented.yml): tests on an emulator.
- [`reproducible.yml`](.github/workflows/reproducible.yml): two independent builds must be byte-identical.
- [`reuse.yml`](.github/workflows/reuse.yml): REUSE compliance.
- [`codeql.yml`](.github/workflows/codeql.yml): code scanning.
- [`refresh-verification-metadata.yml`](.github/workflows/refresh-verification-metadata.yml): regenerates `gradle/verification-metadata.xml` by hand; [`dependabot-verification-metadata.yml`](.github/workflows/dependabot-verification-metadata.yml) does it on Dependabot pull requests.
- [`publish-fdroid.yml`](.github/workflows/publish-fdroid.yml): puts every commit on `main` and every release into the F-Droid repository; [`pages.yml`](.github/workflows/pages.yml) serves it.
- By hand only: [`bootstrap-signing.yml`](.github/workflows/bootstrap-signing.yml), [`cut-release.yml`](.github/workflows/cut-release.yml), [`transparency-monitor.yml`](.github/workflows/transparency-monitor.yml).
- Store screenshots, by hand on a branch: [`screenshots.yml`](.github/workflows/screenshots.yml).
- Stub: [`upstream-rrg.yml`](.github/workflows/upstream-rrg.yml).

## Documentation

- [Architecture](docs/ARCHITECTURE.md), [findings](docs/FINDINGS.md) and [references](REFERENCES.md)
- [Tests with a real Proxmark 5](docs/HARDWARE.md)
- [Reproducible builds](docs/REPRODUCIBLE.md) and [binary transparency](docs/TRANSPARENCY.md)
- [Privacy](docs/PRIVACY.md), [security policy](SECURITY.md) and [contributing](CONTRIBUTING.md)

## Licence

AGPL-3.0-or-later, REUSE-compliant. See `LICENSE` and `LICENSES/`. The app includes the RRG client (GPL-3.0-or-later), bzip2 and lz4; see [references](REFERENCES.md).
