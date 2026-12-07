#!/usr/bin/env python3
"""Every git submodule (native code built into the app) must be listed in native/third_party/licenses.json, at the
commit the repository points to, under a licence that allows selling the app alongside AGPL code, with its licence
text present. Run from the repository root; exits non-zero on any problem."""
import json
import re
import subprocess
import sys

ALLOWED = {"Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "0BSD", "ISC", "Zlib", "MPL-2.0", "CC0-1.0",
           "Unlicense", "AGPL-3.0-or-later", "AGPL-3.0-only", "GPL-3.0-or-later", "GPL-3.0-only",
           "GPL-2.0-or-later", "LGPL-2.1-or-later", "LGPL-3.0-or-later", "LGPL-3.0-only"}

def main() -> int:
    listed = {e["path"]: e for e in json.load(open("native/third_party/licenses.json"))}
    paths = re.findall(r"^\s*path\s*=\s*(\S+)", open(".gitmodules").read(), re.M)
    problems = []
    for path in paths:
        entry = listed.get(path)
        if entry is None:
            problems.append(f"{path}: not listed in native/third_party/licenses.json")
            continue
        if entry["spdx"] not in ALLOWED:
            problems.append(f"{path}: licence {entry['spdx']} is not allowed")
        commit = subprocess.run(["git", "ls-tree", "HEAD", path], capture_output=True, text=True).stdout.split()
        staged = subprocess.run(["git", "ls-files", "-s", path], capture_output=True, text=True).stdout.split()
        pointed = staged[1] if len(staged) > 1 else (commit[2] if len(commit) > 2 else "")
        if pointed and pointed != entry["commit"]:
            problems.append(f"{path}: the repository points to {pointed}, the list says {entry['commit']}")
        try:
            text = open(f"{path}/{entry['license']}", encoding="utf-8", errors="replace").read()
        except OSError as e:
            problems.append(f"{path}: licence text missing ({e}); are the submodules checked out?")
            continue
        if entry["marker"] not in text:
            problems.append(f"{path}: {entry['license']} doesn't read like {entry['spdx']}")
    for path in listed:
        if path not in paths:
            problems.append(f"{path}: listed but not a submodule")
    for p in problems:
        print("ERROR:", p)
    if not problems:
        print(f"native licences ok: {', '.join(e['name'] + ' ' + e['spdx'] for e in listed.values())}")
    return 1 if problems else 0

if __name__ == "__main__":
    sys.exit(main())
