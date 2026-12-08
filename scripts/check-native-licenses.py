#!/usr/bin/env python3
"""Every git submodule (native code built into the app) must be listed in native/third_party/licenses.json, at the
commit the repository points to, under a licence that allows selling the app alongside AGPL code, with its licence
text present. Run from the repository root; exits non-zero on any problem.

Besides the top-level submodules (.gitmodules), the list has:
- submodules of a submodule ("parent": the repository whose tree points to it), of which only the ones listed are
  built and checked out;
- code bundled inside a listed submodule ("bundled": true), pinned by it, whose licence text is checked all the same.

--init checks out the listed submodules of submodules, shallow, and nothing else of theirs."""
import json
import os
import re
import subprocess
import sys

ALLOWED = {"Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "BSD-3-Clause WITH PCRE2-exception", "0BSD", "ISC",
           "Zlib", "MPL-2.0", "CC0-1.0", "Unlicense", "AGPL-3.0-or-later", "AGPL-3.0-only", "GPL-3.0-or-later",
           "GPL-3.0-only", "GPL-2.0-or-later", "LGPL-2.1-or-later", "LGPL-3.0-or-later", "LGPL-3.0-only"}
LIST = "native/third_party/licenses.json"


def git(*args: str) -> str:
    return subprocess.run(["git", *args], capture_output=True, text=True).stdout


def pointed(repo: str, path: str) -> str:
    """The commit [repo] points to at [path] (staged first, then HEAD's)."""
    staged = git("-C", repo, "ls-files", "-s", "--", path).split()
    if len(staged) > 1:
        return staged[1]
    tree = git("-C", repo, "ls-tree", "HEAD", "--", path).split()
    return tree[2] if len(tree) > 2 else ""


def nested(entries):
    """The submodules of submodules, parents before their own."""
    return sorted((e for e in entries if e.get("parent")), key=lambda e: e["path"].count("/"))


def init(entries) -> int:
    for e in nested(entries):
        parent, rel = e["parent"], os.path.relpath(e["path"], e["parent"])
        for depth in (["--depth", "1"], []):
            if subprocess.run(["git", "-C", parent, "submodule", "update", "--init", *depth, "--", rel]).returncode == 0:
                break
        else:
            print(f"ERROR: couldn't check out {e['path']}")
            return 1
    return 0


def main() -> int:
    entries = json.load(open(LIST))
    if sys.argv[1:] == ["--init"]:
        return init(entries)
    listed = {e["path"]: e for e in entries}
    tops = re.findall(r"^\s*path\s*=\s*(\S+)", open(".gitmodules").read(), re.M)
    problems = []
    for path in tops:
        if path not in listed:
            problems.append(f"{path}: not listed in {LIST}")
    for path, e in listed.items():
        parent = e.get("parent")
        if e.get("bundled"):
            if not any(path.startswith(p + "/") for p, o in listed.items() if not o.get("bundled")):
                problems.append(f"{path}: bundled, but not inside a listed submodule")
        elif parent:
            if parent not in listed or listed[parent].get("bundled"):
                problems.append(f"{path}: its parent {parent} isn't a listed submodule")
            else:
                commit = pointed(parent, os.path.relpath(path, parent))
                if not commit:
                    problems.append(f"{path}: not a submodule of {parent}")
                elif commit != e["commit"]:
                    problems.append(f"{path}: {parent} points to {commit}, the list says {e['commit']}")
        elif path not in tops:
            problems.append(f"{path}: listed but not a submodule")
        else:
            commit = pointed(".", path)
            if commit and commit != e["commit"]:
                problems.append(f"{path}: the repository points to {commit}, the list says {e['commit']}")
        if e["spdx"] not in ALLOWED:
            problems.append(f"{path}: licence {e['spdx']} is not allowed")
        try:
            text = open(f"{path}/{e['license']}", encoding="utf-8", errors="replace").read()
        except OSError as err:
            problems.append(f"{path}: licence text missing ({err}); are the submodules checked out (--init for the nested ones)?")
            continue
        if e["marker"] not in text:
            problems.append(f"{path}: {e['license']} doesn't read like {e['spdx']}")
    for p in problems:
        print("ERROR:", p)
    if not problems:
        print(f"native licences ok: {', '.join(e['name'] + ' ' + e['spdx'] for e in entries)}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
