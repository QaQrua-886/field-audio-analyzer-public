"""独立于 CNN 的局部复核。低频抬升和短时窄峰分开统计，不能直接判不良。"""
import numpy as np
from field_audio import RATE
from noise_input import filtered_patches

BANDS = [(100, 125), (125, 250), (100, 250), (250, 500)]
REGIONS = [(100, 500), (500, 20000)]
REVIEW = "局部异常待复核"


def db(p):
    return 10*np.log10(np.maximum(p, 1e-30))


def running_sum(x, n):
    s = np.cumsum(x, axis=-1, dtype=np.float64)
    return s[..., n-1:] - np.pad(s[..., :-n], [(0, 0)]*(x.ndim-1)+[(1, 0)])


def measure(x):
    # 观察整个有效区，复用输入的带通投影，避免二次截波。
    pieces = list(filtered_patches(x))
    start, end = pieces[0][0], pieces[-1][0]+2*RATE
    if any(b[0]-a[0] > 2*RATE for a, b in zip(pieces, pieces[1:])):
        # 长文件补齐原先八个窗之间的空隙。
        pieces = list(filtered_patches(x, count=2+len(x)//RATE))
    sig = np.zeros(end-start)
    weight = np.zeros_like(sig)
    fade = np.hanning(2*RATE).clip(.001)
    for i, part in pieces:
        idx = slice(i-start, i-start+len(part))
        sig[idx] += part*fade
        weight[idx] += fade
    if np.any(weight == 0):
        raise ValueError("有效分析窗中断")
    sig /= weight

    def power(n):
        frames = np.lib.stride_tricks.sliding_window_view(sig, n)[::n//4]
        w = np.hanning(n+1)[:-1]
        return abs(np.fft.rfft(frames*w))**2 * 2.0/(n*(w*w).sum())

    # 1 秒窗，1 Hz 栅格。与中高频底噪对照，避免正常的整体增益差引起复核。
    p = power(RATE)
    avg = p.mean(0)
    bands = np.array([db(avg[lo:hi].sum()) for lo, hi in BANDS])
    high = db(avg[500:20001].sum())
    result = dict(bands=bands, relative=bands-high, spec=avg[100:500], spectrum=avg[100:20001],
                  low=db(p[:, 100:250].sum(1)), start=start/RATE)
    # 250 ms 窗，62.5 ms 步进。12 Hz 滑动带对照本录音时间中位数和良品谱。
    short = power(RATE//4)
    for j, (lo, hi) in enumerate(REGIONS):
        val = db(running_sum(short[:, lo//4:hi//4], 3))
        result["peak"+str(j)] = val.astype(np.float32)
    return result


def transient(m, j, typical):
    energy = m["peak"+str(j)]
    above_self = energy-np.median(energy, axis=0)
    above_ok = energy-typical
    strength = np.minimum(above_self, above_ok)
    # 连续两帧都要抬升，避免把孤立频点的随机波动当成异常。
    pairs = np.minimum(strength[1:], strength[:-1])
    t, k = np.unravel_index(pairs.argmax(), pairs.shape)
    hz = REGIONS[j][0]+4*k
    return dict(strength=float(pairs[t, k]), hz=int(hz), t=m["start"]+t/16.,
                own=float(above_self[t:t+2, k].min()), ok=float(above_ok[t:t+2, k].min()))


def calibrate(normals):
    if len(normals) < 3:
        raise ValueError("至少三条良品")
    ref = {}
    for key in ("bands", "relative"):
        vals = np.stack([m[key] for m in normals])
        med = np.median(vals, axis=0)
        ref[key] = med
        # 以训练良品上界为准，保留 0.2 dB 余量，同时要求至少抬升 1 dB。
        ref[key+"_limit"] = np.maximum(med+1., vals.max(axis=0)+.2)
    spectra = np.stack([m["spec"] for m in normals])
    ref["spec"] = np.median(spectra, axis=0)
    ref["spec8"] = np.median(running_sum(spectra, 8), axis=0)
    ref["spec8_max"] = running_sum(spectra, 8).max(axis=0)
    for j in range(2):
        key = "peak"+str(j)
        typical = np.median([np.median(m[key], axis=0) for m in normals], axis=0)
        ref[key] = typical
        maxima = [transient(m, j, typical)["strength"] for m in normals]
        ref[key+"_limit"] = max(6., max(maxima)+.5)
    return ref


def assess(m, ref):
    hits = []
    for i, (l, h) in enumerate(BANDS):
        if all(m[k][i] > ref[k+"_limit"][i] for k in ("bands", "relative")):
            hits.append(f"{l}–{h} Hz 抬升")
    events = [transient(m, j, ref["peak"+str(j)]) for j in range(2)]
    for j, event in enumerate(events):
        if event["strength"] > ref["peak"+str(j)+"_limit"]:
            hits.append(str(event["hz"]) + " Hz 起的短时尖峰")
    # 分开处理频谱上的局部凸起和时间上的短峰。100–125 Hz 边缘用上面的整带规则。
    # 扫描 125–500 Hz 内的 8 Hz 窄带，同时要求超过同频良品上界和中位数。
    diff = db(running_sum(m["spec"], 8)) - db(ref["spec8"])
    vs_max = db(running_sum(m["spec"], 8)) - db(ref["spec8_max"])
    delta = m["bands"]-ref["bands"]
    narrow = (diff >= 2.) & (vs_max >= 1.) & (np.arange(len(diff)) >= 25)
    k = int(diff[25:].argmax()) + 25
    if delta[2] >= .5 and np.any(narrow):
        k = int(np.argmax(np.where(narrow, diff, -np.inf)))
        hits.append(f"{k+100}–{k+108} Hz 局部凸起")
    return dict(hits=hits, events=events, delta=delta, above_max=float(vs_max[k]),
                bump=k+100, bump_db=float(diff[k]))


def combine(initial, report):
    return REVIEW if initial == "良品" and report["hits"] else initial
