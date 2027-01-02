# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""The rules for all workflows: pinned actions, least privilege, contained secrets."""
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
WORKFLOWS = {path.name: path.read_text() for path in (ROOT / ".github/workflows").glob("*.yml")}
EXPECTED = {
    "bootstrap-signing.yml", "ci.yml", "codeql.yml", "cut-release.yml",
    "dependabot-verification-metadata.yml", "instrumented.yml", "publish-fdroid.yml",
    "refresh-verification-metadata.yml", "release.yml", "reproducible.yml", "reuse.yml",
    "screenshots.yml", "transparency-monitor.yml", "upstream-rrg.yml",
}
MAY_USE_SECRETS = {"bootstrap-signing.yml", "publish-fdroid.yml", "release.yml"}


def triggers(text):
    block = re.search(r"^on:\n((?: .*\n)+)", text, re.MULTILINE).group(1)
    return re.sub(r"#.*", "", block)


class WorkflowTest(unittest.TestCase):
    def test_all_workflows_of_the_plan_exist(self):
        self.assertEqual(EXPECTED - set(WORKFLOWS), set())

    def test_actions_are_pinned_by_commit_with_the_version_as_comment(self):
        for name, text in WORKFLOWS.items():
            for line in re.findall(r"^\s*(?:- )?uses:.*$", text, re.MULTILINE):
                with self.subTest(name, line=line.strip()):
                    self.assertRegex(line, r"uses: [\w./-]+@[0-9a-f]{40} # v\d")

    def test_permissions_are_set_per_job(self):
        for name, text in WORKFLOWS.items():
            with self.subTest(name):
                self.assertRegex(text, r"(?m)^permissions: \{\}$")
                jobs = text.split("\njobs:\n", 1)[1]
                blocks = re.split(r"(?m)^  (?=[\w-]+:$)", jobs)[1:]
                self.assertTrue(blocks)
                for block in blocks:
                    self.assertRegex(block, r"(?m)^    permissions:")

    def test_only_the_signing_workflows_read_secrets(self):
        users = {name for name, text in WORKFLOWS.items() if "secrets." in text}
        self.assertLessEqual(users, MAY_USE_SECRETS)

    def test_one_seed_is_the_only_secret(self):
        names = {name for text in WORKFLOWS.values() for name in re.findall(r"secrets\.(\w+)", text)}
        self.assertEqual(names, {"SIGNING_SEED"})

    def test_nothing_is_signed_or_released_on_its_own(self):
        for name in ("bootstrap-signing.yml", "cut-release.yml"):
            with self.subTest(name):
                self.assertEqual(triggers(WORKFLOWS[name]).split(), ["workflow_dispatch:"])

    def test_the_published_repository_is_checked_every_day(self):
        self.assertIn("cron: '17 6 * * *'", triggers(WORKFLOWS["transparency-monitor.yml"]))

    def test_every_commit_on_main_and_every_tag_is_published(self):
        publish = triggers(WORKFLOWS["publish-fdroid.yml"])
        self.assertIn("branches: [main]", publish)
        self.assertIn("tags: ['v*']", publish)
        self.assertNotIn("pull_request", publish)
        self.assertIn("tags: ['v*']", triggers(WORKFLOWS["release.yml"]))

    def test_pages_gets_the_published_branch_and_never_the_folder_with_the_key(self):
        pages = WORKFLOWS["pages.yml"]
        self.assertIn('workflows: ["Publish F-Droid repo"]', triggers(pages))
        self.assertIn("ref: fdroid-repo", pages)
        self.assertNotIn("secrets.", pages)
        self.assertNotIn("run: ", pages)
        self.assertNotRegex(WORKFLOWS["publish-fdroid.yml"], r"pages: write|upload-pages")

    def test_a_release_is_deployed_too(self):
        # "Cut Release Button" starts the run with its own token. GitHub then does not tell pages.yml that it ended.
        publish, deploy = WORKFLOWS["publish-fdroid.yml"].split("\n  deploy:\n")
        self.assertIn("gh workflow run pages.yml --ref main", deploy)
        self.assertIn("needs: publish", deploy)
        self.assertIn("if: github.event_name == 'workflow_dispatch'", deploy)
        self.assertNotIn("actions: write", publish)
        self.assertNotIn("secrets.", deploy)

    def test_signing_goes_through_the_script_that_runs_the_check_of_fdroid(self):
        for name in ("release.yml", "publish-fdroid.yml", "reproducible.yml"):
            with self.subTest(name):
                self.assertIn("scripts/sign-apk.sh", WORKFLOWS[name])
        for name, text in WORKFLOWS.items():
            with self.subTest(name):
                self.assertNotRegex(text, r"zipalign|apksigner\"? sign")

    def test_checks_run_once_per_push_and_save_their_caches(self):
        for name in ("ci.yml", "codeql.yml", "instrumented.yml", "reproducible.yml"):
            with self.subTest(name):
                self.assertIn("branches: [main]", triggers(WORKFLOWS[name]))
                self.assertIn("cache-read-only: false", WORKFLOWS[name])
                self.assertIn("cancel-in-progress:", WORKFLOWS[name])

    def test_releases_only_read_caches(self):
        for name in ("publish-fdroid.yml", "release.yml"):
            with self.subTest(name):
                self.assertIn("cache-read-only: true", WORKFLOWS[name])
                self.assertNotIn("actions/cache", WORKFLOWS[name])

    def test_every_build_has_the_native_sources_and_the_pinned_tools(self):
        properties = (ROOT / "gradle.properties").read_text()
        ndk = re.search(r"^ndkVersion=(.+)$", properties, re.MULTILINE).group(1)
        cmake = re.search(r"^cmakeVersion=(.+)$", properties, re.MULTILINE).group(1)
        for name, text in WORKFLOWS.items():
            with self.subTest(name):
                if "gradlew" in text or "emulator-test.sh" in text:
                    self.assertIn("submodules: true", text)
                if "Cache the NDK" in text:
                    self.assertIn(f"key: ndk-{ndk}-cmake-{cmake}", text)
                    self.assertIn(f"/ndk/{ndk}", text)
                    self.assertIn(f"/cmake/{cmake}", text)


if __name__ == "__main__":
    unittest.main()
