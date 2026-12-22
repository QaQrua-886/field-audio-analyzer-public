"""底噪模型，每个声道独立运行。"""
import argparse
from pathlib import Path
import numpy as np
import onnxruntime as ort
from field_audio import pcm24, decode, write_csv
from noise_input import OUT, LABELS, extract
from local_review import measure
from peak_review import assess, combine, DEST


def session_for(model):
    opts = ort.SessionOptions()
    opts.intra_op_num_threads = 2
    return ort.InferenceSession(str(model), opts, providers=["CPUExecutionProvider"])


PROFILE = DEST / "review.npz"


def predict(paths, model=OUT / "noise.onnx", profile=PROFILE):
    session = session_for(model)
    if profile is not None:
        with np.load(profile, allow_pickle=False) as saved:
            ref = dict(saved)
    results = []
    for path in paths:
        raw = pcm24(path)
        for i, side in enumerate(("L", "R") if raw.shape[1] == 2 else ("M",)):
            x = decode(raw[:, i])
            data = extract(x)[None]
            level, delta, score, code = [v.item() for v in session.run(
                ["level_dbfs", "delta_db", "ng_score", "decision"], {"band_power": data})]
            if not np.isfinite([level, delta, score]).all():
                raise ValueError("模型输出无效")
            report = assess(measure(x), ref) if profile is not None and code in (0, 1) else {"hits":[]}
            decision = combine(LABELS[code], report)
            why = "、".join(report["hits"])
            results.append(dict(文件=str(path), 声道=side, 带内电平dBFS=round(level, 4),
                                相对良品dB=round(delta, 4), 原判=LABELS[code], 判定=decision, 触发项=why))
            print(f"{path.name}   {side}   {decision}   {level:.3f} dBFS   {delta:+.3f} dB   {why}")
    return results


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="100 Hz 至 20 kHz 底噪复核。仅限 48 kHz PCM24，每次至少 2 秒。")
    parser.add_argument("wav", nargs="+", type=Path)
    parser.add_argument("--model", type=Path, default=OUT / "noise.onnx")
    parser.add_argument("--csv", type=Path)
    parser.add_argument("--profile", type=Path, help="与底噪模型配套的良品参考谱")
    parser.add_argument("--base-only", action="store_true", help="仅运行基础模型")
    args = parser.parse_args()
    if args.csv and (args.csv.suffix.lower() != ".csv" or args.csv.exists()):
        parser.error("需要未占用的 CSV 文件名")
    profile = args.profile or (PROFILE if args.model == OUT / "noise.onnx" else None)
    records = predict(args.wav, args.model, None if args.base_only else profile)
    if args.csv:
        write_csv(args.csv, records)
