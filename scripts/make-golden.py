#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Write the client's output that the tests of :parser read, with a client built from the pinned commit.

  scripts/make-golden.py --client third_party/proxmark3/client/proxmark3

  scripts/make-golden.py --client third_party/proxmark3/client/proxmark3 --device /dev/ttyACM0 --card gym-badge

The text always comes from the real client. The second form reads a real card and writes real-gym-badge files.
In the first form, the cards are:
- low frequency: captures of real cards from the client's own repository, searched offline;
- high frequency and a T5577: scripts/simulate-card.py. It does not touch the files of real cards.
"""
import argparse
import concurrent.futures
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
RRG = ROOT / "third_party/proxmark3"
OUT = ROOT / "parser/src/test/resources/golden"
SIMULATOR = ROOT / "scripts/simulate-card.py"

CAPTURES = {
    "em410x": "lf_EM4102-1", "hid-prox": "lf_HID-proxCardII-05512-11432784-1", "hid-prox-48": "lf_ATA5577_hid_48",
    "awid": "lf_AWID-15-259", "indala": "lf_ATA5577_indala", "io-prox": "lf_IOProx-XSF-01-3B-44725",
    "fdx-b": "lf_HomeAgain1600", "keri": "lf_ATA5577_keri", "paradox": "lf_Paradox-96_40426-APJN08",
    "viking": "lf_ATA5577_viking", "gallagher": "lf_ATA5577_gallagher", "nothing": "lf_NRZ_RF64_fc2-ripple_synthetic",
}
CARDS = {
    "mifare-classic-1k": [], "mifare-classic-4k": [], "mifare-classic-gen1a": [], "mifare-classic-gen4": ["hf mf ginfo"],
    "ntag215": [], "desfire-ev2": [], "seos": [], "iso15693-em": ["hf 15 info"], "iso15693-slix": ["hf 15 info"],
    "iso15693-plain": ["hf 15 info"], "iclass-legacy": ["hf iclass info"], "iclass-se": ["hf iclass info"],
    "none": ["hf 14a reader"], "mifare-classic-keys": ["hf 14a reader", "hf mf autopwn -v"],
}
# File name -> what the simulator gets, and the command.
OTHERS = {
    "hf-iclass-reader": (["iclass-legacy"], "hf iclass reader"),
    "hf-iclass-chk": (["iclass-legacy"], "hf iclass chk -f client/dictionaries/iclass_default_keys.dic"),
    "hf-iclass-chk-none": (["iclass-se"], "hf iclass chk -f client/dictionaries/iclass_elite_keys.dic --elite"),
    "hf-iclass-dump": (["iclass-legacy"], "hf iclass dump -k AEA684A6DAB23278"),
    "hf-15-reader": (["iso15693-slix"], "hf 15 reader"),
    "hf-15-csetuid": (["iso15693-magic-v3"], "hf 15 csetuid -u E004010203040506 --v3"),
    "hf-15-csetuid-none": (["iso15693-slix"], "hf 15 csetuid -u E004010203040506"),
    "hf-15-cfinalize": (["iso15693-magic-v3"], "hf 15 cfinalize -y"),
    "hf-15-cfinalize-none": (["iso15693-slix2"], "hf 15 cfinalize -y"),
    "hf-15-rdbl": (["iso15693-magic-v3"], "hf 15 rdbl -* -b 20"),
    "hf-15-info-iso15693-slix2": (["iso15693-slix2"], "hf 15 info"),
    "hf-mfu-dump": (["ntag215"], "hf mfu dump"),
    "hf-mfu-dump-locked": (["ntag215-password"], "hf mfu dump"),
    "lf-t55xx-detect": (["none", "--low", "t5577"], "lf t55xx detect"),
    "lf-t55xx-detect-locked": (["none", "--low", "t5577-password"], "lf t55xx detect"),
    "lf-t55xx-chk": (["none", "--low", "t5577-password"], "lf t55xx chk -f client/dictionaries/t55xx_default_pwds.dic"),
    "hw-status-module": (["none", "--module"], "hw status"),
    "hw-version": (["none", "--module"], "hw version"),
    "pm5-bwm-ble-status": (["none", "--module"], "pm5 bwm ble status"),
    "pm5-bwm-ble-pairing": (["none", "--module"], "pm5 bwm ble pairing --on -k 482913"),
    "pm5-bwm-wifi-status": (["none", "--module"], "pm5 bwm wifi status"),
    "pm5-bwm-wifi-on": (["none", "--module"], 'pm5 bwm wifi on --ssid "My phone" --pwd "a secret of mine"'),
    "pm5-bwm-idle": (["none", "--module"], "pm5 bwm idle"),
    "pm5-bwm-idle-set": (["none", "--module"], "pm5 bwm idle -t 300"),
    "pm5-bwm-name-set": (["none", "--module"], 'pm5 bwm name --set "Field 1"'),
    "pm5-bwm-ble-status-none": (["none"], "pm5 bwm ble status"),
    "lf-search-t5577-blank": (["none", "--low", "t5577"], "lf search"),
}
# Real sniffs from the client's repository: the file, and the command that shows it.
SNIFFS = {
    "hf-14a-list": ("trace load -f traces/hf_14a_mfu.trace", "hf 14a list -1"),
    "hf-mf-list": ("trace load -f traces/hf_mf_hid_sio_sim.trace", "hf mf list -1"),
    "hf-iclass-list": ("trace load -f traces/hf_iclass_sniff.trace", "hf iclass list -1"),
    "hf-15-list": ("trace load -f traces/hf_15_reader.trace", "hf 15 list -1"),
    "lf-t55xx-sniff": ("data load -f traces/lf_sniff_blue_cloner_em4100.pm3", "lf t55xx sniff -1"),
    "lf-t55xx-sniff-none": ("data load -f traces/lf_sniff_ht2-BC3B8810-acg-reader.pm3", "lf t55xx sniff -1"),
}
# Depends on the computer and not on the card.
VARYING = re.compile(r"^\[.\] (\[ ([0-9A-Fa-f]{2} )+]|time |bruteforce using)")
KEY = re.compile(r"(Key\.+ )[0-9A-Fa-f ]+")
# The header of the output, not of this file. REUSE-IgnoreStart
HEADER = """\
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
# Client: {commit}. Command: {command}. Card: {card}.
"""
# REUSE-IgnoreEnd


def lines(output, command):
    """What the app gets: one line per line or progress update, without the prompt."""
    text = output.split(f"--> {command}\n", 1)[1]
    text = re.sub(r"\x1b\[[0-9;]*m", "", text)
    for part in text.split("\n"):
        *progress, last = part.split("\r")
        yield from (line.rstrip() for line in progress if line.strip())
        yield last.rstrip()


def run(client, home, options, command, last, stop_after=None):
    """[stop_after]: press Enter after so many seconds, for a command that has no end of its own."""
    process = subprocess.Popen(
        [client, *options, "-c", command], cwd=RRG, env={**os.environ, "HOME": home, "LC_ALL": "C"},
        stdin=subprocess.PIPE if stop_after else subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if stop_after:
        time.sleep(stop_after)
    output = process.communicate(b"\n" if stop_after else None, timeout=60)[0]
    found = [line.replace(home, "~") for line in lines(output.decode(), last)]
    found = [line for line in found if not VARYING.match(line)]
    while found and not found[-1]:
        found.pop()
    return found


def read_card(client, home, device, name):
    """Yields a file name, the command and its output, for each command that has something to say about the card."""
    for command, found, more in (("hf search", "Valid ", {"ISO 15693": "hf 15 info", "iCLASS": "hf iclass info", "Gen 4 GTU": "hf mf ginfo"}),
                                 ("lf search", ("Valid ", "Chipset... "), {})):
        output = run(client, home, ["-p", device], command, command)
        if not any(line[4:].startswith(found) for line in output):
            continue
        yield f"{command.replace(' ', '-')}-real-{name}", command, output
        for sign, info in more.items():
            if any(sign in line for line in output if "Searching" not in line):
                output = run(client, home, ["-p", device], info, info)
                yield f"{info.replace(' ', '-')}-real-{name}", info, [KEY.sub(r"\1--", line) for line in output]


def classic_image():
    """The contents of a MIFARE Classic 1K, for the commands that write one."""
    blocks = [bytes([block]) * 16 for block in range(64)]
    blocks[0] = bytes.fromhex("9A3B5C7D8008040046656C646D61726B")
    blocks[3::4] = [bytes.fromhex("FFFFFFFFFFFFFF078069FFFFFFFFFFFF")] * 16
    return b"".join(blocks)


def simulated(client, home, port, card, command, stop_after=None):
    simulator = subprocess.Popen([sys.executable, SIMULATOR, *card, "--port", str(port), "--ready"], stdout=subprocess.PIPE)
    try:
        simulator.stdout.readline()
        return run(client, home, ["-p", f"tcp:127.0.0.1:{port}"], command, command, stop_after)
    finally:
        simulator.kill()
        simulator.communicate()


def write(name, commit, command, card, output):
    OUT.mkdir(parents=True, exist_ok=True)
    text = "".join(f"{line}\n" for line in output)
    (OUT / f"{name}.txt").write_text(HEADER.format(commit=commit, command=command, card=card) + text, encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--client", required=True, type=pathlib.Path)
    parser.add_argument("--device", help="the port of a Proxmark with a real card on it")
    parser.add_argument("--card", help="with --device: a name for the card")
    parser.add_argument("--port", type=int, default=18900, help="the first of the TCP ports to use")
    args = parser.parse_args()
    if bool(args.device) != bool(args.card):
        parser.error("--device and --card go together")
    client = args.client.resolve()
    commit = subprocess.check_output(["git", "rev-parse", "--short=9", "HEAD"], cwd=RRG, text=True).strip()
    if args.device:
        with tempfile.TemporaryDirectory() as home:
            files = list(read_card(client, home, args.device, args.card))
        for name, command, output in files:
            write(name, commit, command, f"real, {args.card}", output)
            print(OUT.relative_to(ROOT) / f"{name}.txt")
        sys.exit(None if files else "The client found no card.")
    jobs = {}
    with tempfile.TemporaryDirectory() as home, concurrent.futures.ThreadPoolExecutor(4) as pool:
        for name, capture in CAPTURES.items():
            command = "lf search -1"
            jobs[f"lf-search-{name}"] = command, f"capture {capture} of the client's repository", pool.submit(
                run, client, home, [], f"data load -f traces/{capture}.pm3; {command}", command)
        simulations = [(["none"], "lf search", "none"),
                       (["none", "--page1", str(RRG / "traces/lf_ATA5577_page1_trace.pm3")], "lf search", "t5577"),
                       *(([card], command, card) for card, more in CARDS.items() for command in ["hf search", *more])]
        for port, (card, command, name) in enumerate(simulations, args.port):
            file = f"{command.removesuffix(' -v').replace(' ', '-')}-{name}"
            jobs[file] = command, f"simulated, {name}", pool.submit(simulated, client, home, port, card, command)
        command = "hf mf sim --1k -u 9A3B5C7D -i -x -e"
        jobs["hf-mf-sim-reader"] = command, "simulated reader", pool.submit(
            simulated, client, home, port + 1, ["mifare-classic-keys", "--reader"], command, 6)
        image, keys = pathlib.Path(home, "image.bin"), pathlib.Path(home, "key.bin")
        image.write_bytes(classic_image())
        keys.write_bytes(b"\xFF" * 192)
        writers = [("hf-mf-cload", "blank-gen1a", f"hf mf cload --1k -f {image}"),
                   ("hf-mf-restore", "mifare-classic-keys", f"hf mf restore --1k --ka -k {keys} -f {image}")]
        for port, (file, card, command) in enumerate(writers, port + 2):
            jobs[file] = command, f"simulated, {card}", pool.submit(simulated, client, home, port, [card], command)
        for port, (file, (card, command)) in enumerate(OTHERS.items(), port + 1):
            # A second file of the same name would get a number.
            own = pathlib.Path(home, file)
            own.mkdir()
            jobs[file] = command, f"simulated, {card[-1]}", pool.submit(simulated, client, str(own), port, card, command)
        command = "hf iclass loclass -f client/resources/iclass_dump.bin"
        jobs["hf-iclass-loclass"] = command, "the client's own example", pool.submit(run, client, home, [], command, command)
        for name, (load, command) in SNIFFS.items():
            jobs[name] = command, f"{load.rsplit('/', 1)[1]} of the client's repository", pool.submit(
                run, client, home, [], f"{load}; {command}", command)
        for name, (command, card, job) in jobs.items():
            write(name, commit, command.replace(home, "~"), card, job.result())
    print(f"{len(jobs)} files in {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
