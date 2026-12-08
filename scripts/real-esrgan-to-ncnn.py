#!/usr/bin/env python3
"""Turns one of Real-ESRGAN's compact models (SRVGGNetCompact, a PyTorch .pth) into ncnn's .param and .bin, with
nothing but Python's standard library: no torch, so nothing in the .pth can run code.

    real-esrgan-to-ncnn.py model.pth out/name [--fp32]

writes out/name.param and out/name.bin (weights in half precision, or single with --fp32). The network: a 3×3
convolution and PReLU, then more of the same, a last 3×3 convolution to 3×scale² channels, a pixel shuffle, plus the
input made larger by repeating its pixels. Its input blob is in0 and its output out0, RGB in 0…1."""
import collections
import pickle
import struct
import sys
import zipfile


class Tensor:
    def __init__(self, storage, offset, size, stride):
        self.storage, self.offset, self.size, self.stride = storage, offset, tuple(size), tuple(stride)

    def values(self):
        n, expected, acc = 1, [], 1
        for s in self.size:
            n *= s
        for s in reversed(self.size):
            expected.insert(0, acc)
            acc *= s
        if n > 1 and tuple(expected) != self.stride:
            raise ValueError(f"not contiguous: {self.size} {self.stride}")
        return struct.unpack_from(f"<{n}f", self.storage, self.offset * 4)


def load(path):
    """The .pth's tensors by name. Only an ordered dict of float tensors is allowed: any other object refuses the file."""
    archive = zipfile.ZipFile(path)
    prefix = archive.namelist()[0].split("/")[0]

    class Reader(pickle.Unpickler):
        def find_class(self, module, name):
            if (module, name) == ("collections", "OrderedDict"):
                return collections.OrderedDict
            if (module, name) == ("torch._utils", "_rebuild_tensor_v2"):
                return lambda storage, offset, size, stride, *rest: Tensor(storage, offset, size, stride)
            if (module, name) == ("torch", "FloatStorage"):
                return "float"
            raise pickle.UnpicklingError(f"not allowed in a model: {module}.{name}")

        def persistent_load(self, pid):
            kind, dtype, key, _location, _numel = pid
            if kind != "storage" or dtype != "float":
                raise pickle.UnpicklingError(f"not a float storage: {pid}")
            return archive.read(f"{prefix}/data/{key}")

    with archive.open(f"{prefix}/data.pkl") as f:
        found = Reader(f).load()
    weights = found.get("params_ema") or found.get("params")
    if not isinstance(weights, dict):
        raise ValueError("no params in the model")
    return weights


def convert(weights, out, half):
    convs = sorted({int(k.split(".")[1]) for k in weights if k.endswith(".bias")})
    last = convs[-1]
    layers = ["Input in0 0 1 in0", "Split split0 1 2 in0 in0_a in0_b"]
    blobs = ["in0", "in0_a", "in0_b"]
    data = bytearray()
    prev = "in0_a"
    for i in convs:
        w, b = weights[f"body.{i}.weight"], weights[f"body.{i}.bias"]
        o, c, kh, kw = w.size
        top = f"c{i}"
        layers.append(f"Convolution conv{i} 1 1 {prev} {top} 0={o} 1={kw} 11={kh} 4={kw // 2} 5=1 6={o * c * kh * kw}")
        blobs.append(top)
        values = w.values()
        if half:
            data += struct.pack("<I", 0x01306B47)  # ncnn's tag for half-precision weights
            packed = struct.pack(f"<{len(values)}e", *values)
            data += packed + b"\0" * (-len(packed) % 4)
        else:
            data += struct.pack("<I", 0) + struct.pack(f"<{len(values)}f", *values)
        data += struct.pack(f"<{o}f", *b.values())
        prev = top
        if i != last:
            slope = weights[f"body.{i + 1}.weight"]
            top = f"p{i}"
            layers.append(f"PReLU prelu{i} 1 1 {prev} {top} 0={slope.size[0]}")
            blobs.append(top)
            data += struct.pack(f"<{slope.size[0]}f", *slope.values())
            prev = top
    channels = weights[f"body.{last}.weight"].size[0]
    scale = int(round((channels // 3) ** 0.5))
    if scale * scale * 3 != channels:
        raise ValueError(f"the last convolution's {channels} channels aren't 3×scale²")
    layers.append(f"PixelShuffle shuffle 1 1 {prev} shuffled 0={scale}")
    layers.append(f"Interp nearest 1 1 in0_b base 0=1 1={scale}.0 2={scale}.0")
    layers.append("BinaryOp add 2 1 shuffled base out0 0=0")
    blobs += ["shuffled", "base", "out0"]
    with open(out + ".param", "w") as f:
        f.write(f"7767517\n{len(layers)} {len(blobs)}\n" + "\n".join(layers) + "\n")
    with open(out + ".bin", "wb") as f:
        f.write(data)
    return scale, len(convs)


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if len(args) != 2:
        print(__doc__)
        return 2
    scale, convs = convert(load(args[0]), args[1], "--fp32" not in sys.argv)
    print(f"{args[1]}: x{scale}, {convs} convolutions")
    return 0


if __name__ == "__main__":
    sys.exit(main())
