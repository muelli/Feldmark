#!/bin/bash
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
# Puts the pictures of ScreenshotTest into the metadata for the stores. Run that test first:
#   ./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest'
set -euo pipefail
cd "$(dirname "$0")/.."
from=app/build/screenshots
to=fastlane/metadata/android

# usage: put FOLDER PICTURE...   numbers the pictures in the order that the store shows
put() {
    local folder=$to/$1 number=0
    shift
    rm -rf "$folder"
    mkdir -p "$folder"
    for picture in "$@"; do
        number=$((number + 1))
        cp "$from/$picture.png" "$folder/$number.png"
    done
}

put en-US/images/phoneScreenshots en-light/{1-scan,2-card,3-sniff,5-terminal,6-device} en-dark/{1-scan,4-library}
put de-DE/images/phoneScreenshots de-light/{1-scan,2-card,3-sniff,5-terminal,6-device}
put en-US/images/tenInchScreenshots en-tablet/{1-scan,3-sniff}
