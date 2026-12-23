<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Releasing

**Nothing is released yet.** Every commit on `main` is published in the project's own F-Droid repository as `<versionCode>-rc`. F-Droid does not install these on its own: the metadata names the latest release as the current version. Releases start by hand, as below.

## Before the first release

1. Keep a copy of the signing seed outside GitHub. GitHub never shows a secret again, and without the seed, nobody can publish an update that installs over the old version.
2. Do the tests in [HARDWARE.md](HARDWARE.md). None of the features has been released to anyone before.
3. In the repository settings under Pages, the source is "GitHub Actions". "Deploy Pages" serves the branch `fdroid-repo` after each run of "Publish F-Droid repo".

## A release

A release is a commit on `main` with the tag `v<versionCode>`. The version code is the number of commits, including the merge of the release notes.

1. Everything on `main` is green.
2. On a new branch from `main`, work out the version code. It counts one commit for the notes and one for the merge.

   ```bash
   N=$(( $(git rev-list --count origin/main) + 2 )); echo $N
   ```
3. Write `fastlane/metadata/android/en-US/changelogs/$N.txt`, and the same for `de-DE`: at most 500 characters on what a user will notice. In `CHANGELOG.md`, move "Unreleased" to that version. Commit both as one commit.
4. Merge the pull request with a merge commit before anything else is merged. Check that the count is right:

   ```bash
   git fetch && git rev-list --count origin/main
   ```
5. Run the workflow "Cut Release Button" on `main`. It sets the tag, and starts "Release", "Publish F-Droid repo", and "Reproducible build".
6. Once the repository is live: add `schedule: [{cron: '17 6 * * *'}]` to `transparency-monitor.yml`. `test_nothing_is_signed_or_released_on_its_own` must change with it.
7. Run "Transparency monitor". Add the repository to F-Droid on a phone, and install the app from there.

## Inclusion in f-droid.org

F-Droid asks for at least 6 months of public development, and this repository is public only since 22 December 2026. An exception applies: the author already maintains another app on F-Droid, KabelWacht. See the [inclusion policy](https://f-droid.org/docs/Inclusion_Policy).

[`fdroid/io.github.muelli.feldmark.yml`](../fdroid/io.github.muelli.feldmark.yml) is the recipe. F-Droid builds the app from source, compares it with our signed APK, and then publishes ours.

1. In the recipe, set `versionName`, `versionCode`, `CurrentVersion`, and `CurrentVersionCode` to the release. Set `commit` to the full hash of its commit, not to the tag.
2. Run F-Droid's own build job on it. It needs Podman or Docker, about 15 GB of disk space, and access to `registry.gitlab.com`.

   ```bash
   scripts/fdroid-build-check.sh
   ```
3. Copy the recipe without its comments to `metadata/` in a public fork of [fdroiddata](https://gitlab.com/fdroid/fdroiddata), on a new branch.
4. Open a merge request with the title "New app: Feldmark". Keep the checklist of the template, and use this text:

> **Please introduce the functions and usage of your app in summary, and also attach some screenshots.**
>
> Feldmark drives a Proxmark 5, a tool for testing RFID and NFC cards, from a phone over Bluetooth, Wi-Fi, or USB. It identifies cards, finds their keys, reads, writes, and emulates them, and listens to a card and its reader. It is meant for authorised security testing and for one's own cards. Without a Proxmark, it can only show and edit saved cards.
>
> The screenshots are in `fastlane/`.
>
> **Please elaborate why you wrote this app. Please highlight the unique functions it provides over other similar apps in F-Droid.**
>
> The Proxmark client needs a computer and typed commands. Feldmark has buttons for the usual steps, and the complete client in a terminal for the rest. The app contains the unchanged client from the RRG repository, which runs in a separate process.
>
> **Notes for the review**
>
> - The project is younger than 6 months. I already maintain KabelWacht (`com.github.muelli.kabelwacht`) on F-Droid.
> - The build is reproducible, and `AllowedAPKSigningKeys` is set.
> - The scanner finds binaries in the submodules `proxmark3` and `lz4`: recordings of cards, test data, and firmware for the Proxmark itself. The app contains none of them. `scandelete` removes them, and the APK stays identical.
> - `INTERNET` is needed for the Wi-Fi connection to the Proxmark. The app contacts nothing else.
> - There is no split by ABI, because the APK has about 11 MB for each ABI.

This is a draft. Add to the second answer why you wrote the app.
