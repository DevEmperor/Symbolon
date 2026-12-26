#!/usr/bin/env python3
"""Builds everything that belongs to a release into one folder, and publishes it if asked to.

    tools/release.py FOLDER              the AppImage, the APK and the signed release.json
    tools/release.py FOLDER --publish    the same, and then a release at GitHub with them

What is new comes from the section of this version in CHANGELOG.md, the version itself from the file VERSION. The release key is the one of
the app, see android/app/build.gradle.kts. "Updates" in docs/PROTOCOL.md explains release.json.
"""

import base64
import datetime
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import zipfile

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def run(*command, cwd=ROOT, **options):
    print("+", *command, flush=True)
    return subprocess.run(command, cwd=cwd, check=True, **options)


def section(version):
    """What CHANGELOG.md says about this version."""
    with open(ROOT + "/CHANGELOG.md") as file:
        found = re.search(rf"^## {re.escape(version)}\b[^\n]*\n(.*?)(?=^## |\Z)", file.read(), re.M | re.S)
    if not found:
        sys.exit(f"CHANGELOG.md says nothing about {version}")
    return found[1].strip()


def highlights(text):
    """The first list of the section. The programs show it before somebody updates."""
    lines = []
    for line in text.splitlines():
        if line.startswith("- "):
            lines.append(line[2:].strip())
        elif lines and line.startswith("  "):
            lines[-1] += " " + line.strip()
        elif lines:
            break
    lines = [re.sub(r"\[([^]]*)\]\([^)]*\)|[*`]", r"\1", line) for line in lines]
    if len(lines) > 8 or any(len(line) > 95 for line in lines):
        sys.exit("The first list of this version is too long to be read before an update. The rest belongs into a second one below it")
    return lines


def about(path, **more):
    with open(path, "rb") as file:
        data = file.read()
    return {"name": os.path.basename(path), "size": len(data), "sha256": hashlib.sha256(data).hexdigest(), **more}


def check(apk):
    """The app is complete without the library for the way over the internet, so nobody would notice that it is missing."""
    with zipfile.ZipFile(apk) as file:
        libraries = [name for name in file.namelist() if name.endswith("/libsymbolon_far.so")]
        if libraries != ["lib/arm64-v8a/libsymbolon_far.so"]:
            sys.exit(f"The app has these libraries from the folder far: {libraries}")
        if os.path.expanduser("~").encode() in file.read(libraries[0]):
            sys.exit("The library from the folder far says where it was built")


def main():
    folder = os.path.abspath(sys.argv[1])
    os.makedirs(folder, exist_ok=True)
    with open(ROOT + "/VERSION") as file:
        version = file.read().strip()
    text = section(version)
    if "--publish" in sys.argv:
        if run("git", "status", "--porcelain", capture_output=True, text=True).stdout:
            sys.exit("There are changes that are not committed")
        if f"v{version}" not in run("git", "tag", "--points-at", "HEAD", capture_output=True, text=True).stdout.split():
            sys.exit(f"The current commit does not have the tag v{version}")

    run("far/rust.sh", "far/licenses.py", "--check")
    run("bash", "packaging/appimage/build.sh", folder, cwd=ROOT + "/desktop")
    image = f"{folder}/Symbolon-{version}-x86_64.AppImage"
    apk = f"{folder}/Symbolon-{version}.apk"
    run("far/rust.sh", "far/build.sh", "app")
    run("./gradlew", "-q", "assembleRelease", cwd=ROOT + "/android")
    shutil.copyfile(ROOT + "/android/app/build/outputs/apk/release/app-release.apk", apk)
    check(apk)
    said = run(image, "--version", capture_output=True, text=True).stdout.split()
    if said != ["symbolon", version]:
        sys.exit(f"The AppImage says that it is {said}")

    code = sum(int(part) * weight for part, weight in zip(version.split("."), (10_000, 100, 1)))
    news = json.dumps({"format": 1, "version": version, "date": datetime.date.today().isoformat(), "notes": highlights(text),
                       "files": {"linux-x86_64": about(image), "android": about(apk, code=code)}}, ensure_ascii=False, indent=1)
    unsigned = folder + "/news.json"
    with open(unsigned, "w") as file:
        file.write(news)
    run("./gradlew", "-q", "signNews", f"-Psymbolon.news={unsigned}", cwd=ROOT + "/android")
    with open(unsigned + ".signed") as file:
        signature = file.read().strip()
    os.remove(unsigned)
    os.remove(unsigned + ".signed")
    # the PC programs that are already out there will use exactly this key
    with open(ROOT + "/desktop/data/release-key.pem", "rb") as file:
        key = serialization.load_pem_public_key(file.read())
    key.verify(base64.b64decode(signature), ("Symbolon release\n" + news).encode(), padding.PKCS1v15(), hashes.SHA256())
    with open(folder + "/release.json", "w") as file:
        json.dump({"signed": news, "signature": signature}, file, ensure_ascii=False, indent=1)
    print(news)

    if "--publish" in sys.argv:
        with open(folder + "/notes.md", "w") as file:
            file.write(text + "\n")
        run("git", "push", "origin", "HEAD", f"v{version}")
        # the assets first, so that nobody finds a release without its files
        run("gh", "release", "create", f"v{version}", image, apk, folder + "/release.json", "--draft", "--verify-tag", "--title", f"Symbolon {version}", "--notes-file", folder + "/notes.md")
        run("gh", "release", "edit", f"v{version}", "--draft=false", "--latest")
        os.remove(folder + "/notes.md")


if __name__ == "__main__":
    main()
