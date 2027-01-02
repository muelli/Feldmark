# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""The F-Droid recipe and the texts for the stores."""
import base64
import hashlib
import pathlib
import re
import subprocess
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
RECIPE = (ROOT / "fdroid/io.github.muelli.feldmark.yml").read_text()
FASTLANE = ROOT / "fastlane/metadata/android"


class FdroidTest(unittest.TestCase):
    def test_only_our_signature_is_allowed(self):
        pem = (ROOT / "signing/app-cert.pem").read_text()
        body = re.search(r"-----BEGIN CERTIFICATE-----(.*?)-----END", pem, re.DOTALL).group(1)
        digest = hashlib.sha256(base64.b64decode(body)).hexdigest()
        self.assertIn(f"AllowedAPKSigningKeys: {digest}\n", RECIPE)

    def test_the_folders_without_app_code_are_left_out_of_the_scan(self):
        block = re.search(r"    scandelete:\n((?:      - .*\n)+)", RECIPE).group(1)
        folders = re.findall(r"- (.+)", block)
        self.assertIn("third_party/proxmark3/traces", folders)
        for folder in folders:
            with self.subTest(folder):
                submodule = ROOT / "/".join(folder.split("/")[:2])
                if not any(submodule.iterdir()):
                    self.skipTest("the submodules are not checked out")
                self.assertTrue((ROOT / folder).exists())

    def test_the_recipe_names_the_ndk_of_the_build(self):
        ndk = re.search(r"    ndk: (.+)", RECIPE).group(1)
        self.assertIn(ndk, (ROOT / "gradle.properties").read_text())

    def test_every_language_has_texts_of_the_allowed_length(self):
        for language in ("en-US", "de-DE"):
            for name, longest in (("title", 50), ("short_description", 80), ("full_description", 4000)):
                with self.subTest(language, name=name):
                    text = (FASTLANE / language / f"{name}.txt").read_text().strip()
                    self.assertTrue(0 < len(text) <= longest)
            self.assertTrue(list((FASTLANE / language / "images/phoneScreenshots").glob("*.png")))

    def test_the_own_repository_takes_every_language(self):
        workflow = (ROOT / ".github/workflows/publish-fdroid.yml").read_text()
        self.assertIn("cp -r fastlane/metadata/android/* ", workflow)

    def test_the_own_repository_names_the_latest_release(self):
        workflow = (ROOT / ".github/workflows/publish-fdroid.yml").read_text()
        expressions = re.findall(r'-e "(s/\^CurrentVersion[^"]+)"', workflow)
        self.assertEqual(len(expressions), 2)
        command = ["sed"] + [part for e in expressions for part in ("-e", e.replace("$CURRENT_CODE", "117"))]
        result = subprocess.run(command, input=RECIPE, capture_output=True, text=True, check=True).stdout
        self.assertIn("\nCurrentVersion: '117'\nCurrentVersionCode: 117\n", result)


if __name__ == "__main__":
    unittest.main()
