"""读取 48 kHz PCM24，逐样点无损拆分，并核对输出。"""
import csv
import hashlib
from pathlib import Path
import struct
import wave

import numpy as np

BASE = Path(__file__).resolve().parent
TRAINING = BASE.parents[1] / "训练库"
RATE = 48000


def pcm24(path):
    data = path.read_bytes()
    if data[:4] != b"RIFF" or data[8:12] != b"WAVE":
        raise ValueError(f"WAV header: {path}")
    pos = 12
    fmt = samples = None
    while pos + 8 <= len(data):
        tag, size = struct.unpack_from("<4sI", data, pos)
        pos += 8
        if tag in (b"fmt ", b"data") and pos + size > len(data):
            raise ValueError(f"Truncated chunk: {path}")
        if tag == b"fmt ":
            fmt = data[pos:pos + size]
        if tag == b"data":
            if samples is not None:
                raise ValueError(f"Multiple data chunks: {path}")
            samples = data[pos:pos + size]
        pos += size + (size % 2)
    if not fmt or not samples:
        raise ValueError(f"Empty WAV: {path}")
    code, channels, rate, _, stride, bits = struct.unpack_from("<HHIIHH", fmt)
    if code == 65534 and fmt[24:40] == bytes.fromhex("0100000000001000800000aa00389b71"):
        code = 1
    if (code, rate, bits) != (1, RATE, 24) or channels not in (1, 2) or stride != 3 * channels or len(samples) % stride:
        raise ValueError(f"Expected PCM24, 48k, 1/2 channels: {path}")
    return np.frombuffer(samples, dtype=np.uint8).reshape(-1, channels, 3)


def decode(samples):
    a, b, c = samples.astype(np.int32).T
    raw = a + (b << 8) + (c << 16)
    return (((raw ^ 8388608) - 8388608) / 8388608.0).astype(np.float32)


def write_csv(path, records):
    with path.open("w", encoding="utf-8-sig", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=list(records[0]))
        writer.writeheader()
        writer.writerows(records)


def split(root, out):
    rows = []
    hashes = {}
    for label in ("良品", "不良"):
        folder = out / "单声道" / label
        folder.mkdir(parents=True, exist_ok=True)
        files = sorted((root / label).rglob("*.wav"))
        if not files:
            raise ValueError(label)
        for path in files:
            samples = pcm24(path)
            relative = path.relative_to(root).as_posix()
            for i, side in enumerate(("L", "R") if samples.shape[1] == 2 else ("M",)):
                mono = samples[:, i].tobytes()
                digest = hashlib.sha256(mono).hexdigest()
                if digest in hashes:
                    raise ValueError(f"Duplicate audio: {relative}, {hashes[digest]}")
                hashes[digest] = relative
                target = folder / (path.stem + "_" + side + ".wav")
                with wave.open(str(target), "wb") as f:
                    f.setparams((1, 3, RATE, 0, "NONE", ""))
                    f.writeframes(mono)
                if pcm24(target).tobytes() != mono:
                    raise ValueError(f"PCM mismatch: {relative}")
                x = decode(samples[:, i])
                rows.append(dict(source=relative, side=side, label=label, mono=target.relative_to(out).as_posix(),
                                 frames=len(x), seconds=round(len(x)/RATE, 5), sha256=digest,
                                 rms_dbfs=round(float(10*np.log10(np.mean(x*x)+1e-15)), 2),
                                 peak_dbfs=round(float(20*np.log10(np.abs(x).max()+1e-15)), 2),
                                 clipped=int((np.abs(x) >= 1-2**-23).sum())))
    write_csv(out / "清单.csv", rows)
    return rows


def read_mono(path):
    raw = pcm24(path)
    if raw.shape[1] != 1:
        raise ValueError("Training input must be mono")
    return decode(raw[:, 0])


if __name__ == "__main__":
    import sys
    split(TRAINING, BASE / "runs" / sys.argv[1])
