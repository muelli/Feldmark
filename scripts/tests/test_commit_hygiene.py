# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""The commit rules hold in the hook, in the history check and in the file check."""
import os
import pathlib
import shutil
import subprocess
import tempfile
import unittest

SCRIPTS = pathlib.Path(__file__).resolve().parents[1]
# Built from parts, so that the file check does not report this test.
UNLISTED = "someone" + "@company.example"
PERSON = "1+person@users.noreply.github.com"
CO_AUTHOR = "Co-authored" + "-by: A B <a@example.org>"


class CommitHygieneTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.repo = pathlib.Path(self.tmp.name)
        # The configuration of the machine must not change the result.
        self.env = {
            **os.environ,
            "GIT_CONFIG_GLOBAL": os.devnull,
            "GIT_CONFIG_SYSTEM": os.devnull,
        }
        for name in ("AUTHOR", "COMMITTER"):
            self.env[f"GIT_{name}_NAME"] = "A Person"
            self.env[f"GIT_{name}_EMAIL"] = PERSON
        self.git("init", "-q", "-b", "main")
        shutil.copytree(SCRIPTS, self.repo / "scripts", ignore=shutil.ignore_patterns("__pycache__"))

    def run_in_repo(self, *args, **env):
        return subprocess.run(
            args, cwd=self.repo, env={**self.env, **env}, capture_output=True, text=True
        )

    def git(self, *args, **env):
        result = self.run_in_repo("git", *args, **env)
        self.assertEqual(result.returncode, 0, result.stderr)
        return result

    def check(self, *args):
        return self.run_in_repo("python3", "-I", "scripts/commit_hygiene.py", *args)

    def commit(self, message, **env):
        self.git("commit", "-q", "--allow-empty", "-m", message, **env)

    def assert_history(self, ok, text=""):
        result = self.check("history")
        self.assertEqual(result.returncode == 0, ok, result.stdout + result.stderr)
        self.assertIn(text, result.stdout + result.stderr)

    def test_clean_history_passes(self):
        self.commit("Add a thing\n\nThe body: with a colon, and https://example.org.")
        self.assert_history(True)

    def test_co_author_line_fails(self):
        self.commit("Add a thing\n\n" + CO_AUTHOR)
        self.assert_history(False, "Co-authored")

    def test_co_author_line_fails_in_any_case_and_in_the_body(self):
        self.commit("Add a thing\n\n" + CO_AUTHOR.upper() + "\n\nMore text.")
        self.assert_history(False)

    def test_other_generated_trailers_fail(self):
        for line in (
            "Claude-Session: https://example.org/x",
            "Generated-by: a tool",
            "Assisted-by: a tool",
            "\N{ROBOT FACE} Generated with [A Tool](https://example.org)",
            "Signed-off-by: A Person <person@example.org>",
        ):
            with self.subTest(line):
                self.commit("Add a thing\n\n" + line)
                self.assert_history(False)
                self.git("update-ref", "-d", "HEAD")

    def test_dependabot_may_sign_off(self):
        line = "Signed-off-by: dependabot[bot] <support@github.com>"
        self.commit(
            "Bump a thing\n\n" + line,
            GIT_AUTHOR_EMAIL="49699333+dependabot[bot]@users.noreply.github.com",
        )
        self.assert_history(True)

    def test_unlisted_address_fails_as_author_committer_and_in_message(self):
        for env, message in (
            ({"GIT_AUTHOR_EMAIL": UNLISTED}, "Add a thing"),
            ({"GIT_COMMITTER_EMAIL": UNLISTED.upper()}, "Add a thing"),
            ({}, "Add a thing\n\nAsk " + UNLISTED),
        ):
            with self.subTest(env=env, message=message):
                self.commit(message, **env)
                self.assert_history(False, "not listed")
                self.git("update-ref", "-d", "HEAD")

    def test_example_address_is_fine_in_a_message_but_not_as_identity(self):
        self.commit("Add a thing\n\nMail person@example.org.")
        self.assert_history(True)
        self.commit("Add a thing", GIT_AUTHOR_EMAIL="person@example.org")
        self.assert_history(False, "author")

    def test_kotlin_labels_are_not_addresses(self):
        (self.repo / "Main.kt").write_text("\n".join(["this@MainActivity.finish()", "super@Outer.close()"]))
        self.git("add", ".")
        self.assertEqual(self.check("files").returncode, 0)

    def test_an_old_bad_commit_still_fails(self):
        self.commit("Bad\n\n" + CO_AUTHOR)
        self.commit("Good")
        self.assert_history(False)

    def test_unlisted_address_in_a_tracked_file_fails(self):
        (self.repo / "notes.md").write_text("fine\n")
        self.git("add", ".")
        self.assertEqual(self.check("files").returncode, 0)
        (self.repo / "notes.md").write_text(f"first\nmail {UNLISTED}\n")
        self.git("add", ".")
        result = self.check("files")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("notes.md:2", result.stdout + result.stderr)

    def test_the_installed_hook_rejects_and_accepts(self):
        setup = self.run_in_repo("bash", "scripts/setup.sh")
        self.assertEqual(setup.returncode, 0, setup.stderr)
        attempt = ("git", "commit", "-q", "--allow-empty", "-m")
        self.assertNotEqual(self.run_in_repo(*attempt, "Bad\n\n" + CO_AUTHOR).returncode, 0)
        self.assertNotEqual(self.run_in_repo(*attempt, "Bad", GIT_AUTHOR_EMAIL=UNLISTED).returncode, 0)
        good = self.run_in_repo(*attempt, "Good")
        self.assertEqual(good.returncode, 0, good.stderr)

    def test_the_hook_ignores_comments_and_the_verbose_diff(self):
        message = self.repo / "msg"
        message.write_text(
            f"Good\n# {CO_AUTHOR}\n"
            "# ------------------------ >8 ------------------------\n"
            f"+{CO_AUTHOR}\n"
        )
        result = self.check("message", str(message))
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
