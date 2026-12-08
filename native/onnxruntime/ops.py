"""
Lists the operators Booklark's ONNX models use, for ONNX Runtime's reduced-operator build (ops.config: one line per
domain and opset, "domain;opset;op,op,...").

    ops.py [--piper piper-voices.json] [--ocr OcrPacks.kt] [--extra file.config]... model.onnx...

Models given as files are read whole (the models themselves and the same models as ONNX Runtime optimised them, which
ops.sh writes). The Piper catalogue's voices and the script recognisers are read over the network without their
weights: an ONNX file keeps its graph's nodes before the weights and its opsets after them, so only the start and the
end are fetched. The protobuf is read by hand (field numbers from onnx.proto), so nothing needs installing.
"""
import argparse
import mmap
import re
import subprocess
import sys
from collections import defaultdict

HF = "https://huggingface.co/"


def varint(b, i):
    r = s = 0
    while True:
        c = b[i]
        i += 1
        r |= (c & 0x7F) << s
        s += 7
        if c < 0x80:
            return r, i


def fields(b, i, end):
    """(field, wire type, value, (start, end)) for each field of the message in b[i:end]."""
    while i < end:
        key, i = varint(b, i)
        f, t = key >> 3, key & 7
        if t == 0:
            v, i = varint(b, i)
            yield f, t, v, None
        elif t == 1:
            yield f, t, None, (i, i + 8)
            i += 8
        elif t == 5:
            yield f, t, None, (i, i + 4)
            i += 4
        elif t == 2:
            n, i = varint(b, i)
            yield f, t, None, (i, i + n)
            i += n
        else:
            raise ValueError("wire type %d at %d" % (t, i))


def text(b, r):
    return bytes(b[r[0]:r[1]]).decode()


def graph(b, s, e, ops):
    for f, t, _, r in fields(b, s, e):
        if f == 1 and t == 2:  # GraphProto.node
            node(b, *r, ops)


def node(b, s, e, ops):
    op = domain = ""
    for f, t, _, r in fields(b, s, e):
        if f == 4:  # op_type
            op = text(b, r)
        elif f == 7:  # domain
            domain = text(b, r)
        elif f == 5 and t == 2:  # an attribute: the subgraphs of If, Loop and Scan
            for af, at, _, ar in fields(b, *r):
                if af in (6, 11) and at == 2:  # g, graphs
                    graph(b, *ar, ops)
    ops.add((domain or "ai.onnx", op))


def opsets(b, s, e):
    """ModelProto.opset_import found in b[s:e], as {domain: version}."""
    found = {}
    for f, t, _, r in fields(b, s, e):
        if f == 8 and t == 2:
            domain, version = "", 0
            for of, _, ov, orr in fields(b, *r):
                if of == 1:
                    domain = text(b, orr)
                elif of == 2:
                    version = ov
            found[domain or "ai.onnx"] = version
    return found


def read(path):
    """The operators of the ONNX file at path, as {(domain, op)}, and its opsets."""
    with open(path, "rb") as fh:
        b = mmap.mmap(fh.fileno(), 0, access=mmap.ACCESS_READ)
        ops = set()
        for f, t, _, r in fields(b, 0, len(b)):
            if f == 7 and t == 2:  # ModelProto.graph
                graph(b, *r, ops)
        return ops, opsets(b, 0, len(b))


def ranged(url, start, end=None):
    r = "%d-%s" % (start, "" if end is None else end)
    return subprocess.run(["curl", "-sSfL", "--retry", "3", "-r", r, url], check=True, capture_output=True).stdout


def remote(url, size=4 << 20):
    """read() for a model on a server that answers ranges, fetching its nodes and its opsets but not its weights."""
    head = ranged(url, 0, size - 1)
    i = 0
    while True:  # ModelProto's fields up to the graph
        key, j = varint(head, i)
        f, t = key >> 3, key & 7
        if t == 0:
            _, i = varint(head, j)
            continue
        n, k = varint(head, j)
        if f == 7:
            start, length = k, n
            break
        i = k + n
    ops, p = set(), start
    while p < start + length:  # the graph's nodes come first
        key, j = varint(head, p)
        if key != (1 << 3 | 2):
            break
        n, k = varint(head, j)
        if k + n > len(head):
            if len(head) < size:
                raise ValueError("%s ends inside a node" % url)
            return remote(url, size * 4)  # weights kept in Constant nodes: read further
        node(head, k, k + n, ops)
        p = k + n
    tail = ranged(url, start + length)
    return ops, opsets(tail, 0, len(tail))


def piper(catalogue):
    import json
    with open(catalogue) as fh:
        cat = json.load(fh)
    base = HF + "rhasspy/piper-voices/resolve/%s/" % cat["revision"]
    for v in cat["voices"]:
        onnx = next(f["path"] for f in v["files"] if f["path"].endswith(".onnx"))
        yield v["key"], base + onnx


def ocr(packs):
    """The script recognisers OcrPacks.kt pins: script("id", "name", "revision", ...)."""
    with open(packs) as fh:
        source = fh.read()
    for pid, rev in re.findall(r'script\(\s*"(\w+)",\s*"[^"]*",\s*"([0-9a-f]{40})"', source):
        yield pid, HF + "PaddlePaddle/%s_PP-OCRv5_mobile_rec_onnx/resolve/%s/inference.onnx" % (pid, rev)


def main():
    a = argparse.ArgumentParser(description=__doc__.strip().splitlines()[0])
    a.add_argument("--piper")
    a.add_argument("--ocr")
    a.add_argument("--extra", action="append", default=[])
    a.add_argument("--header", action="append", default=[])
    a.add_argument("models", nargs="*")
    args = a.parse_args()

    want = defaultdict(set)

    def add(name, ops, opset):
        for domain, op in ops:
            want[(domain, opset[domain])].add(op)
        print(name, opset.get("ai.onnx"), len(ops), "operators", file=sys.stderr, flush=True)

    for p in args.models:
        add(p.rsplit("/", 1)[-1], *read(p))
    remotes = []
    if args.piper:
        remotes += piper(args.piper)
    if args.ocr:
        found = list(ocr(args.ocr))
        if not found:
            raise SystemExit("no script recognisers found in " + args.ocr)
        remotes += found
    for name, url in remotes:
        add(name, *remote(url))
    for p in args.extra:
        with open(p) as fh:
            for line in fh:
                if line.strip() and not line.startswith("#"):
                    domain, version, names = line.strip().split(";")
                    want[(domain, int(version))].update(names.split(","))
    for line in args.header:
        print("# " + line)
    for domain, version in sorted(want):
        print("%s;%d;%s" % (domain, version, ",".join(sorted(want[(domain, version)]))))


if __name__ == "__main__":
    main()
