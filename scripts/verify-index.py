#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
# From the fdroid-app skill, assets/verify-index.py.
"""Check a published F-Droid repository index against what you expect.

A publish workflow can go green having silently dropped or duplicated a
version, so verify the live index rather than the workflow status.

    verify-index.py https://<owner>.github.io/<repo>/fdroid/repo
    verify-index.py <repo-url> --app org.example.app --expect 99 --expect 96

Exits non-zero when a versionCode appears twice, when an expected version is
missing, or when the index cannot be read, so it drops straight into CI.
"""
import argparse
import json
import sys
import urllib.request


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("repo_url", help=".../fdroid/repo (no trailing index file)")
    ap.add_argument("--app", help="application id; default: every app in the index")
    ap.add_argument("--expect", type=int, action="append", default=[],
                    help="versionCode that must be present (repeatable)")
    args = ap.parse_args()

    url = args.repo_url.rstrip("/") + "/index-v2.json"
    try:
        with urllib.request.urlopen(url, timeout=30) as response:
            index = json.load(response)
    except Exception as exc:  # network, HTTP, JSON: all equally fatal here
        print(f"FAIL: cannot read {url}: {exc}")
        return 2

    packages = index.get("packages", {})
    if args.app:
        packages = {k: v for k, v in packages.items() if k == args.app}
        if not packages:
            print(f"FAIL: {args.app} is not in the index")
            return 1

    failed = False
    for app_id, package in sorted(packages.items()):
        versions = [v["manifest"] for v in package.get("versions", {}).values()]
        codes = [v["versionCode"] for v in versions]
        print(f"{app_id}:")
        for manifest in sorted(versions, key=lambda m: m["versionCode"]):
            print(f"  {manifest['versionCode']}  {manifest.get('versionName', '')}")

        duplicates = {c for c in codes if codes.count(c) > 1}
        if duplicates:
            # Two files claiming one versionCode: usually the same commit
            # published twice, once by a branch push and once by its tag.
            print(f"  FAIL: versionCode published more than once: {sorted(duplicates)}")
            failed = True

        missing = [c for c in args.expect if c not in codes]
        if missing:
            print(f"  FAIL: expected versionCode(s) missing: {missing}")
            failed = True

    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
