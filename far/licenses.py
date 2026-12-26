#!/usr/bin/env python3
"""Writes down whose work is in the way over the internet, with the texts of the licences. Both programs bring this file along.

    far/rust.sh far/licenses.py           after every change of Cargo.lock
    far/rust.sh far/licenses.py --check   only says whether it is up to date
"""
import json
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.realpath(__file__))
OUT = os.path.join(HERE, "../android/app/src/main/assets/licenses/far.txt")
TARGETS = ["x86_64-unknown-linux-gnu", "aarch64-linux-android"]


def cargo(*words):
    return subprocess.run(["cargo", *words], cwd=HERE, check=True, capture_output=True, text=True).stdout


def used():
    """Name and version of everything that ends up in one of the two files."""
    found = set()
    for target in TARGETS:
        for line in cargo("tree", "--locked", "-e", "normal", "--target", target, "--prefix", "none", "-f", "{p}").splitlines():
            name, version = line.split()[:2]
            found.add((name, version.removeprefix("v")))
    return found


def texts(folder):
    for name in sorted(os.listdir(folder)):
        path = os.path.join(folder, name)
        if re.match(r"(?i)(licen[cs]e|copying|notice|copyright|unlicense)", name):
            for file in [path] if os.path.isfile(path) else sorted(os.path.join(path, n) for n in os.listdir(path)):
                with open(file, encoding="utf-8", errors="replace") as opened:
                    yield "\n".join(line.rstrip() for line in opened.read().strip().splitlines())


def main():
    wanted = used()
    packages = [p for p in json.loads(cargo("metadata", "--locked", "--format-version", "1"))["packages"]
                if (p["name"], p["version"]) in wanted and p["source"]]
    packages.sort(key=lambda p: (p["name"].lower(), p["version"]))
    lines, owners, without = [], {}, []
    for package in packages:
        lines.append(f'{package["name"]} {package["version"]}, {package["license"] or "see below"}\n    {package["repository"] or "https://crates.io/crates/" + package["name"]}')
        found = list(texts(os.path.dirname(package["manifest_path"])))
        for text in found:
            owners.setdefault(text, []).append(package["name"])
        if not found:
            without.append(package["name"])
    content = "The way over the internet in Symbolon (the folder far) is built with these packages:\n\n" + "\n".join(lines)
    content += "\n\nThese name their licence, but bring no text of it along: " + ", ".join(sorted(set(without)))
    for text, names in sorted(owners.items(), key=lambda item: (-len(item[1]), item[1])):
        content += "\n\n" + "=" * 80 + "\n" + ", ".join(sorted(set(names))) + "\n" + "=" * 80 + "\n\n" + text
    content += "\n"

    before = open(OUT, encoding="utf-8").read() if os.path.exists(OUT) else ""
    if "--check" in sys.argv:
        sys.exit(None if content == before else "The licences in the app are of another Cargo.lock. Run far/licenses.py")
    with open(OUT, "w", encoding="utf-8") as file:
        file.write(content)
    print(f"{len(packages)} packages, {len(owners)} texts, {len(content) // 1024} KB, without a text: {len(without)}")


if __name__ == "__main__":
    main()
