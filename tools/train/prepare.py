"""按用户指定的采集组划分验证折，同一源的左右声道保持同组。"""
from pathlib import Path
from field_audio import TRAINING, split, write_csv
from noise_input import OUT


def prepare():
    groups = {}
    names = set()
    for label in ("良品", "不良"):
        for path in sorted((TRAINING / label).rglob("*.wav")):
            rel = path.relative_to(TRAINING)
            if len(rel.parts) != 3:
                raise ValueError("请按 训练库/标签/组名/文件.wav 存放录音")
            key = (label, path.stem.casefold())
            if key in names:
                raise ValueError("同一标签下的 WAV 文件名必须唯一")
            names.add(key)
            groups.setdefault(rel.parts[1], set()).add(label)
    if len(groups) < 2 or any(len(labels) != 2 for labels in groups.values()):
        raise ValueError("至少需要两个采集组，每组都要有良品和不良")
    folds = {name: i for i, name in enumerate(sorted(groups), 1)}
    OUT.mkdir(parents=True, exist_ok=False)
    rows = split(TRAINING, OUT)
    for row in rows:
        row["fold"] = folds[Path(row["source"]).parts[1]]
    for k in folds.values():
        if sum(r["label"] == "良品" and r["fold"] != k for r in rows) < 3:
            raise ValueError("每次留出一组后，训练部分仍需至少三条良品声道")
    write_csv(OUT / "训练集.csv", rows)
    print(len(rows), "channels,", len(groups), "groups")


if __name__ == "__main__":
    prepare()
