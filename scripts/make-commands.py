#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Write the list of commands that the terminal completes, from the help of a client built from the pinned commit.

  scripts/make-commands.py --client third_party/proxmark3/client/proxmark3

The client's own doc/commands.json is no source: it lacks more than a hundred commands, "hf mf list" among them.
Each line has the command, what it does, and its options, with tabs between them.
"""
import argparse
import os
import pathlib
import re
import subprocess
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "parser/src/main/resources/io/github/muelli/feldmark/parser/commands.txt"
COLOUR = re.compile(r"\x1b\[[0-9;]*m")
SECTION = re.compile(r"^-{20,}\n(\S.*?) *\navailable offline: (?:yes|no)\n\n", re.M)
OPTION = re.compile(r"^    (-\S+(?: \S+)*)(?: {2,}(.*))?$")
# The app has a button for that.
LEFT_OUT = {"quit", "exit"}


def commands(text):
    """The lines of the list. A group has a section too, which only names its commands."""
    parts = SECTION.split(COLOUR.sub("", text))
    for name, body in sorted(zip(parts[1::2], parts[2::2])):
        if name in LEFT_OUT or name.endswith(" help"):
            continue
        summary = body.split("\n", 1)[0].strip() if name != "help" else "Show all commands"
        options = []
        found = re.search(r"^options:\n(.*?)(?:\n\n|\Z)", body, re.M | re.S)
        for line in found.group(1).split("\n") if found else []:
            match = OPTION.match(line)
            if match and "--help" not in match.group(1):
                options.append("  ".join(part.strip() for part in match.groups() if part and part.strip()))
        yield "\t".join([name, summary.replace("\t", " "), *(option.replace("\t", " ") for option in options)])


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--client", required=True, type=pathlib.Path)
    client = parser.parse_args().client.resolve()
    commit = subprocess.run(["git", "rev-parse", ":third_party/proxmark3"], cwd=ROOT, check=True, capture_output=True, text=True)
    with tempfile.TemporaryDirectory() as home:
        # The client ends this with an error code.
        output = subprocess.run([client, "--fulltext"], env={**os.environ, "HOME": home, "LC_ALL": "C"},
                                stdin=subprocess.DEVNULL, capture_output=True, text=True).stdout
    lines = list(commands(output))
    if len(lines) < 1000:
        raise SystemExit(f"only {len(lines)} commands: has the format of the help changed?")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    # REUSE-IgnoreStart
    OUT.write_text("\n".join([
        "# SPDX-FileCopyrightText: 2026 Proxmark3 contributors",
        "# SPDX-License-Identifier: GPL-3.0-or-later",
        f"# Client: {commit.stdout.strip()}. Made by scripts/make-commands.py.",
        *lines]) + "\n")
    # REUSE-IgnoreEnd
    print(f"{len(lines)} commands in {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
