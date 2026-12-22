#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Accept only listed e-mail addresses, and reject generated trailers.

usage: commit_hygiene.py message FILE   the commit-msg hook: message and identity of a new commit
       commit_hygiene.py history        every commit that HEAD can reach
       commit_hygiene.py files          every tracked file
"""
import re
import subprocess
import sys

# An address that is not listed is an error, so an unwanted one need not be named here.
# Contributors use their GitHub noreply address.
IDENTITIES = {"muelli@cryptobitch.de", "noreply@github.com"}
IDENTITY_DOMAINS = {"users.noreply.github.com"}
# In messages and files, these are fine as well.
TEXT_ADDRESSES = IDENTITIES | {"support@github.com", "git@github.com"}
TEXT_DOMAINS = IDENTITY_DOMAINS | {"example.org", "example.com"}
# this@Outer.member and super@Outer.member are Kotlin, not addresses.
ADDRESS = re.compile(r"(?<![\w.+%-])(?!(?:this|super)@)[\w.+%-]+(?:\[bot\])?@(?:[\w-]+\.)+[a-z]{2,}\b", re.IGNORECASE)
GENERATED = re.compile(
    r"^\W*(?:co-authored-by|co-developed-by|assisted-by|generated-by|claude-[\w-]+)\s*:"
    r"|^\W*generated with\b",
    re.IGNORECASE,
)
SIGN_OFF = re.compile(r"^\s*signed-off-by\s*:", re.IGNORECASE)
DEPENDABOT = "49699333+dependabot[bot]@users.noreply.github.com"
SCISSORS = re.compile(r"^# -+ >8 -+$", re.MULTILINE)


def git(*args, stdin=None):
    return subprocess.run(
        ["git", *args], input=stdin, check=True, stdout=subprocess.PIPE
    ).stdout


def listed(address, addresses, domains):
    address = address.lower()
    return address in addresses or address.rpartition("@")[2] in domains


def unlisted_in_text(text):
    return [a for a in ADDRESS.findall(text) if not listed(a, TEXT_ADDRESSES, TEXT_DOMAINS)]


def problems(author, committer, message):
    found = []
    for what, identity in (("author", author), ("committer", committer)):
        address = re.search(r"<([^<>]*)>", identity)
        if not address or not listed(address.group(1), IDENTITIES, IDENTITY_DOMAINS):
            found.append(f"address of the {what} is not listed")
    if unlisted_in_text(message):
        found.append("address in the message is not listed")
    for line in message.splitlines():
        # Dependabot always signs off. No other author may.
        sign_off = SIGN_OFF.match(line) and DEPENDABOT not in author
        if GENERATED.match(line) or sign_off:
            found.append(f"generated trailer: {line.strip()}")
    return found


def check_message(path):
    with open(path, encoding="utf-8", errors="replace") as file:
        text = SCISSORS.split(file.read())[0]
    message = git("stripspace", "--strip-comments", stdin=text.encode()).decode()
    author = git("var", "GIT_AUTHOR_IDENT").decode(errors="replace")
    committer = git("var", "GIT_COMMITTER_IDENT").decode(errors="replace")
    return problems(author, committer, message)


def check_history():
    # The whole history, because a push with [skip ci] is never checked on its own.
    log = git("log", "-z", "--format=%h%x01%an <%ae>%x01%cn <%ce>%x01%B").decode(errors="replace")
    found = []
    for entry in filter(None, log.split("\0")):
        commit, author, committer, message = entry.split("\x01", 3)
        found += [f"{commit}: {problem}" for problem in problems(author, committer, message)]
    return found


def check_files():
    found = []
    for path in filter(None, git("ls-files", "-z").decode().split("\0")):
        try:
            with open(path, "rb") as file:
                lines = file.read().decode(errors="replace").splitlines()
        except (IsADirectoryError, FileNotFoundError):  # a submodule, or deleted but not staged
            continue
        found += [
            f"{path}:{number}: address is not listed"
            for number, line in enumerate(lines, 1)
            if unlisted_in_text(line)
        ]
    return found


def main(args):
    if len(args) == 2 and args[0] == "message":
        found = check_message(args[1])
    elif args == ["history"]:
        found = check_history()
    elif args == ["files"]:
        found = check_files()
    else:
        sys.exit(__doc__)
    for problem in found:
        print(f"commit hygiene: {problem}", file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
