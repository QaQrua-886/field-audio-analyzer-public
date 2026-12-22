"""在同条录音两侧取平均功率；100 Hz 起点单独对照良品。"""
import numpy as np
from noise_input import OUT, LOW_HZ, HIGH_HZ
from local_review import REVIEW, db, transient, calibrate as old_calibrate

DEST = OUT.parent / "review"
WIDTH = 8
FLANK = 32
SPIKE_DB = 3.
START_DB = 2.
BACK_DB = 1.
BLOCK = 5


def calibrate(normals):
    old = old_calibrate(normals)
    ref = {k: v for k, v in old.items() if k.startswith("peak")}
    ref["good_power"] = np.mean([m["spectrum"] for m in normals], axis=0)
    return ref


def local_peaks(power, flank=FLANK):
    """按 1 Hz 步进扫描 8 Hz 峰。只在完整带内选双侧局部极大值。"""
    if flank <= 0:
        raise ValueError("侧带宽度必须为正")
    # 直接对窗口求和，避免强峰之后的弱信号在前缀和相减时丢失精度。
    s = np.lib.stride_tricks.sliding_window_view(power, WIDTH).mean(-1)
    k = np.flatnonzero((s[1:-1] >= s[:-2]) & (s[1:-1] > s[2:]))+1
    if not len(k):
        return []
    w = np.minimum(np.minimum(k, len(power)-WIDTH-k), flank)
    offsets = np.arange(flank)[None, :]
    include = offsets < w[:, None]
    left = np.where(include, power[np.maximum(0, k[:, None]-1-offsets)], 0.).sum(1)/w
    right = np.where(include, power[np.minimum(len(power)-1, k[:, None]+WIDTH+offsets)], 0.).sum(1)/w
    base = (left+right)*.5
    ratio = db(s[k])-db(base)
    valid = np.where((s[k] > left) & (s[k] > right))[0]
    if not len(valid):
        return []
    # 返回所有超过门槛的峰。无超限时保留最强候选用于核查。
    order = valid[np.argsort(-ratio[valid])]
    peaks = []
    for j in order:
        # 避免恰好 3 dB 的浮点舍入误报，显示前判断。
        bad = bool(ratio[j] > SPIKE_DB + 1e-10)
        if not bad and peaks:
            break
        if any(abs(int(k[j])+LOW_HZ-p["start"]) < WIDTH for p in peaks):
            continue
        peaks.append(dict(start=int(k[j])+LOW_HZ, side=int(w[j]), peak_db=float(db(s[k[j]])),
                          left_db=float(db(left[j])), right_db=float(db(right[j])),
                          avg_db=float(db(base[j])), rise=float(ratio[j]), bad=bad))
    return peaks


def lift(power, good):
    """从 100 Hz 开始，遇连续两段回落才结束，遇到中间单段凹陷继续找。"""
    first = float(db(power[0])-db(good[0]))
    if first < START_DB - 1e-10:
        return first, None
    edges = np.arange(0, len(power), BLOCK)
    trend = db(np.add.reduceat(power, edges))-db(np.add.reduceat(good, edges))
    below = trend < BACK_DB
    stop = np.flatnonzero(below[:-1] & below[1:])
    # 若起始两段即回落，仅报告 100 Hz 这一个频点。
    last = max(0, int(edges[stop[0]])-1) if len(stop) else len(power)-1
    return first, LOW_HZ+last


def assess(m, ref):
    power = m["spectrum"]
    if "good_power" not in ref or power.shape != (HIGH_HZ-LOW_HZ+1,) or ref["good_power"].shape != power.shape:
        raise ValueError("请使用尖峰与抬升版本的良品参考谱")
    peaks = local_peaks(power)
    bad = bool(peaks and peaks[0]["bad"])
    first, end = lift(power, ref["good_power"])
    hits = []
    if bad:
        p = peaks[0]
        hits.append(f'{p["start"]}–{p["start"]+WIDTH} Hz 尖峰比两侧均值高 {p["rise"]:.3f} dB')
    if end is not None:
        span = "100" if end == LOW_HZ else f"100–{end}"
        hits.append(f"{span} Hz 抬升，起点 {first:+.2f} dB")
    events = [transient(m, j, ref["peak"+str(j)]) for j in range(2)]
    for j, event in enumerate(events):
        if event["strength"] > ref["peak"+str(j)+"_limit"]:
            hits.append(str(event["hz"]) + " Hz 起的短时尖峰")
    return dict(hits=hits, bad=bad, peaks=peaks, first=first, end=end, events=events)


def combine(initial, report):
    if initial != "良品":
        return initial
    if report.get("bad"):
        return "不良"
    return REVIEW if report["hits"] else initial
