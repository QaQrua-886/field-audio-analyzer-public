"""按带内总电平执行单向底噪规则。"""
import csv
import hashlib
import json
import numpy as np
import torch
from torch import nn
import onnx
import onnxruntime as ort
from field_audio import pcm24, decode, write_csv
from noise_input import OUT, LABELS, extract, level, EDGES


LOW_DB = 6.0
# 仅将数值上近零的带内功率列为无信号，远低于 24 位信号的单个量化级。
SILENT_DBFS = -160.0


def db(p):
    return p.clamp_min(1e-20).log() * (10.0 / np.log(10))


class FloorNet(nn.Module):
    def __init__(self, normal):
        super().__init__()
        self.register_buffer("reference", torch.tensor(float(np.median(level(normal))), dtype=torch.float32))
        # 先按每条录音平均功率计算分频段基线，再取良品中位数。
        target = np.median(normal.mean(axis=(1, 3)), axis=0)
        self.register_buffer("spectrum", db(torch.from_numpy(target)).view(1, 1, 64, 1))
        self.layers = nn.Sequential(
            nn.Conv2d(1, 4, (3, 3), padding=1), nn.ReLU(),
            nn.AvgPool2d((4, 1)), nn.Conv2d(4, 4, (3, 3), padding=1), nn.ReLU(),
            nn.AvgPool2d((4, 8)), nn.Flatten(), nn.Linear(16, 1))
        # 非负权重约束使任何频段的下降都不能单独增加不良分数。
        with torch.no_grad():
            for layer in self.layers:
                if isinstance(layer, (nn.Conv2d, nn.Linear)):
                    layer.weight.uniform_(.02, .12)
                    layer.bias.zero_()
            self.layers[-1].bias.fill_(-1.)

    def forward(self, p):
        total = db(p.sum(2).mean((1, 2)))
        delta = total - self.reference
        # 对每个两秒窗的频带平均功率取正向超量，保留 8 个时间位置。
        local = db(p.mean(3, keepdim=True)) - self.spectrum
        # 显著窄带干扰也能大幅抬升总底噪，避免在频段平均池化中被稀释。
        excess = torch.maximum(local, delta.view(-1, 1, 1, 1)).clamp(0., 48.) / 6.
        logits = self.layers(excess.permute(0, 3, 2, 1)).flatten()
        score = torch.where(delta < 0, torch.zeros_like(delta), torch.sigmoid(logits))
        decision = (score >= .5).long()
        decision = torch.where(delta <= -LOW_DB + 0.00002, torch.full_like(decision, 2), decision)
        decision = torch.where(total <= SILENT_DBFS, torch.full_like(decision, 3), decision)
        return logits, total, delta, score, decision


def fit(a, labels):
    torch.manual_seed(886)
    model = FloorNet(a[labels == 0])
    p = torch.from_numpy(a)
    y = torch.tensor(labels, dtype=torch.float32)
    # 规则已经兜底的样本不反向推动网络学习相反标签，验证仍覆盖全部录音。
    use = level(a) >= float(model.reference)
    target = y[use]
    if not 0 < target.sum() < len(target):
        raise ValueError("本训练折中，达到良品参考电平的样本需包含两类，请检查分组及标签")
    weights = torch.where(target > 0, .5/target.sum(), .5/(1-target).sum())
    optim = torch.optim.AdamW(model.parameters(), lr=.02)
    for _ in range(90):
        optim.zero_grad()
        logits = model(p[use])[0]
        loss = nn.functional.binary_cross_entropy_with_logits(logits, target, weight=weights, reduction="sum")
        if not torch.isfinite(loss):
            raise ValueError("训练数值异常")
        loss.backward()
        optim.step()
        with torch.no_grad():
            for layer in model.layers:
                if isinstance(layer, (nn.Conv2d, nn.Linear)):
                    layer.weight.clamp_(min=0.)
    return model.eval()


def read_set():
    with (OUT / "训练集.csv").open(encoding="utf-8-sig") as f:
        rows = list(csv.DictReader(f))
    features = []
    for r in rows:
        raw = pcm24(OUT / r["mono"])
        if raw.shape[1] != 1 or hashlib.sha256(raw.tobytes()).hexdigest() != r["sha256"]:
            raise ValueError("训练文件与清单不一致 " + r["mono"])
        features.append(extract(decode(raw[:, 0])))
    return rows, np.stack(features)


def export(model, a):
    path = OUT / "noise.onnx"
    data = torch.from_numpy(a)
    torch.save(model.state_dict(), OUT / "noise.pt")
    names = ["raw_logit", "level_dbfs", "delta_db", "ng_score", "decision"]
    torch.onnx.export(model, data[:1], str(path), input_names=["band_power"], output_names=names,
                      dynamic_axes={name: {0:"batch"} for name in ["band_power"] + names},
                      opset_version=17, dynamo=False)
    onnx.checker.check_model(str(path))
    session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    values = session.run(None, {"band_power": a})
    with torch.no_grad():
        expected = model(data)
    for actual, want in zip(values[:-1], expected[:-1]):
        np.testing.assert_allclose(actual, want.numpy(), rtol=1e-5, atol=1e-4, equal_nan=False)
    np.testing.assert_array_equal(values[-1], expected[-1].numpy())
    return values


def counts(y, pred):
    tn, fp, fn, tp = map(int, np.bincount(2*y.astype(int) + pred.astype(int), minlength=4))
    return dict(tn=tn, fp=fp, fn=fn, tp=tp,
                accuracy=(tn+tp)/len(y) if len(y) else None,
                balanced_accuracy=(tn/(tn+fp)+tp/(tp+fn))/2 if (tn+fp)*(tp+fn) else None)


def main():
    torch.set_num_threads(2)
    torch.use_deterministic_algorithms(True)
    OUT.mkdir(exist_ok=True)
    rows, a = read_set()
    y = np.array([int(r["label"] != "良品") for r in rows])
    folds = np.array([int(r["fold"]) for r in rows])
    print("Input", a.shape)
    records = [None]*len(rows)
    decisions = np.full(len(rows), -1)
    for k in sorted(set(folds)):
        test = folds == k
        for key in ("sha256", "source"):
            if {r[key] for r, t in zip(rows, test) if t} & {r[key] for r, t in zip(rows, test) if not t}:
                raise ValueError(key)
        model = fit(a[~test], y[~test])
        with torch.no_grad():
            _, levels, deltas, scores, codes = model(torch.from_numpy(a[test]))
        decisions[test] = codes.numpy()
        print("fold", k, "OK median", float(model.reference), "decisions", codes.tolist())
        for i, lev, delta, score, code in zip(np.flatnonzero(test), levels, deltas, scores, codes.tolist()):
            r = rows[i]
            records[i] = dict(文件=r["mono"], 标签=r["label"], 折=k, 带内电平dBFS=round(float(lev), 4),
                本折良品中位数=round(float(model.reference), 4), 差值dB=round(float(delta), 4),
                本轮判定=LABELS[code], 不良分数=round(float(score), 6),
                依据="信号检查" if code >= 2 else "偏低放行" if delta < 0 else "正向频谱CNN",
                结果="需复核" if code >= 2 else "正确" if code == y[i] else "漏检" if y[i] else "误报")
    assert (decisions >= 0).all()
    write_csv(OUT / "分组验证.csv", records)
    final = fit(a, y)
    vals = export(final, a)
    direct = decisions < 2
    meta = dict(band_hz=[100, 20000], low_review_db=LOW_DB, silence_dbfs=SILENT_DBFS,
                labels=LABELS, n=len(y), reference_dbfs=float(final.reference),
                review_count=int((~direct).sum()), cv=counts(y[direct], decisions[direct]),
                band_starts_hz=(EDGES[:-1]*2).tolist())
    write_csv(OUT / "全量模型回放.csv", [
        dict(文件=r["mono"], 标签=r["label"], 差值dB=round(float(delta), 5), 回放结果=LABELS[code])
        for r, delta, code in zip(rows, vals[2], vals[4])])
    (OUT / "metrics.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf8")
    print(meta["cv"], meta["reference_dbfs"])


if __name__ == "__main__":
    main()
