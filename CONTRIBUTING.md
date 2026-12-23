<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Contributing to Feldmark

Contributions of code, bug reports, translations and documentation are welcome.

## Getting started

1. Clone the repository and run `scripts/setup.sh`. It installs the git hooks and fetches the submodules.
2. You need JDK 21 and the Android SDK (compile SDK 37.1, NDK 27.2.12479018, CMake 3.22.1).
3. Build and test with `scripts/ci-local.sh`. Run `scripts/emulator-test.sh` for the tests on an emulator.
4. More on builds, versions, and CI is in [development](docs/DEVELOPMENT.md).

## Ground rules

- **Licence.** Contributions are licensed under **AGPL-3.0-or-later**.
- **REUSE.** Every file carries an SPDX header, or an entry in `REUSE.toml` where a header is not possible. Run `reuse lint`; CI enforces it.
- **No proprietary dependencies.** Only Google Maven (`androidx`, `com.android`, `com.google`) and Maven Central. No Google Play Services, no analytics, no trackers, no crash reporters. `licensee` checks dependency licences in `./gradlew build`.
- **Reproducible builds.** Nothing that makes the release build non-deterministic; `reproducible.yml` checks it.
- **Dependency verification.** A new or bumped dependency needs `gradle/verification-metadata.xml` refreshed: run the *Refresh dependency verification metadata* workflow on your branch. Dependabot pull requests get this automatically.
- **Workflows.** Pin actions by commit with the version as a comment, and set permissions per job. `scripts/tests/test_workflows.py` checks this.
- **Text.** User-facing English is British English, in `strings.xml`.

## Commits

- Branch from `main`, one concern per commit, clear commit messages.
- A commit message ends with its body: no co-author lines and no other generated trailers. The hook and CI reject them.
- A work package is two commits: `WPnn: lead tests for <feature> [skip ci]` with failing tests, then `WPnn: <feature>` with the tests green.

## Bugs and security issues

- Bugs: open a [GitHub issue](https://github.com/muelli/Feldmark/issues).
- Security problems: follow [`SECURITY.md`](SECURITY.md), not a public issue.

## Code of conduct

This project follows the [Code of Conduct](CODE_OF_CONDUCT.md).
