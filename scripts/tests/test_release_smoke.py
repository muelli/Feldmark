# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
import importlib.util
import pathlib
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "release-smoke.py"
spec = importlib.util.spec_from_file_location("release_smoke", SCRIPT)
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)


class ScreenTest(unittest.TestCase):
    def test_texts_and_their_centres(self):
        xml = (
            "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">"
            '<node text="" content-desc="" bounds="[0,0][100,200]">'
            '<node text="Connect" content-desc="" bounds="[10,20][30,60]" />'
            '<node text="" content-desc="Back" bounds="[0,0][10,10]" /></node></hierarchy>\n'
        )
        self.assertEqual(smoke.parse_nodes(xml), [("Connect", (20, 40)), ("Back", (5, 5))])


if __name__ == "__main__":
    unittest.main()
