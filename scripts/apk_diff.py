# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""usage: apk_diff.py A.apk B.apk  -- list zip entries whose contents differ."""
import hashlib
import sys
import zipfile


def digests(path):
    with zipfile.ZipFile(path) as z:
        return {i.filename: hashlib.sha256(z.read(i)).hexdigest() for i in z.infolist()}


a, b = digests(sys.argv[1]), digests(sys.argv[2])
for name in sorted(set(a) | set(b)):
    if a.get(name) != b.get(name):
        print("differs:", name)
