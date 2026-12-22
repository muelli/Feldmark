#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Sign a release APK so that f-droid.org can verify it.
#
#   KS_PASS=... scripts/sign-apk.sh <keystore.p12> <key alias> <unsigned.apk> <signed.apk>
#
# f-droid.org builds the tag itself, copies our signature onto its own build (apksigcopier) and verifies
# the signature over the whole file. The release must therefore be Gradle's output plus the signature,
# byte for byte. Synctang's v485 failed that check, and these are the lessons:
#   - no zipalign of our own: it may pad entries differently from Gradle. Only check the alignment.
#   - no v1 signature: it adds files to the APK. minSdk is 31, which does not need it.
#   - --alignment-preserved: without it, apksigner 36 and 37 move the entries while signing.
#   - fixed build-tools, those that Gradle uses, not the newest on the machine.
# The last step runs the check of f-droid.org, so that a release it could not verify fails here.
set -euo pipefail

BUILD_TOOLS_VERSION=36.0.0

[ $# -eq 4 ] || { echo "usage: KS_PASS=... $0 <keystore.p12> <key alias> <unsigned.apk> <signed.apk>" >&2; exit 2; }
keystore="$1" alias="$2" unsigned="$3" signed="$4"
: "${KS_PASS:?set KS_PASS to the keystore passphrase}"
export KS_PASS

tools="${ANDROID_HOME:?set ANDROID_HOME}/build-tools/$BUILD_TOOLS_VERSION"
[ -x "$tools/apksigner" ] || { echo "sign-apk: build-tools $BUILD_TOOLS_VERSION are not installed" >&2; exit 1; }
command -v apksigcopier >/dev/null || { echo "sign-apk: apksigcopier is missing (pip install apksigcopier)" >&2; exit 1; }

"$tools/zipalign" -c 4 "$unsigned"
"$tools/apksigner" sign \
  --alignment-preserved --v1-signing-enabled false \
  --ks "$keystore" --ks-pass env:KS_PASS --ks-key-alias "$alias" \
  --out "$signed" "$unsigned"
PATH="$tools:$PATH" apksigcopier compare "$signed" --unsigned "$unsigned"
echo "sign-apk: signed $signed; the signature verifies on the unsigned build"
