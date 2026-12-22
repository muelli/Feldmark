# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""The list of commands, made from the client's help."""
import importlib.util
import pathlib
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "make-commands.py"
spec = importlib.util.spec_from_file_location("make_commands", SCRIPT)
make_commands = importlib.util.module_from_spec(spec)
spec.loader.exec_module(make_commands)

LINE = "-" * 87
HELP = f"""{LINE}
hf mf help{' ' * 15}
available offline: yes

help             This help

{LINE}
\x1b[32mhf mf rdbl\x1b[0m{' ' * 15}
available offline: no

Read MIFARE Classic block
More about it

usage:
    hf mf rdbl [-hv] --blk <dec>

options:
    -h, --help                     This help
    --blk <dec>                    block number
                                   from 0
    -v, --verbose                  verbose output

examples/notes:
    hf mf rdbl --blk 0            

{LINE}
quit{' ' * 21}
available offline: yes

Quit the Proxmark3 client terminal
"""


class CommandsTest(unittest.TestCase):
    def test_one_line_per_command(self):
        self.assertEqual(list(make_commands.commands(HELP)),
                         ["hf mf rdbl\tRead MIFARE Classic block\t--blk <dec>  block number\t-v, --verbose  verbose output"])


if __name__ == "__main__":
    unittest.main()
