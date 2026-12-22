"""底噪模型。只对 100–20000 Hz 做功率和时频特征计算。"""
import numpy as np
from field_audio import RATE, BASE

OUT = BASE / "runs" / "model"
LOW_HZ, HIGH_HZ = 100, 20000
PATCH = 2 * RATE
FRAME = RATE // 2
STEP = FRAME // 2
WINDOW = np.hanning(FRAME)
# 2 Hz 分辨率。100–164 Hz 使用 4 Hz 频带，之后按对数加宽。
EDGES = np.r_[np.arange(50, 82, 2), np.rint(np.geomspace(82, 10001, 49)).astype(int)]
assert len(EDGES) == 65 and np.all(np.diff(EDGES) > 0)
LABELS = ("良品", "不良", "低电平待复核", "无带内信号")


def filtered_patches(x, count=8):
    if len(x) < PATCH:
        raise ValueError("每声道至少需要 2 秒，采样率 48 kHz")
    # 长录音使用 6 秒上下文及周期 Hann 平方窗，避免非整频的强工频成分在截断处泄漏。
    # 从中央有效区恢复幅度，边缘过渡各留 1 秒。短录音依然只保留带内 FFT 频点。
    span = min(len(x)//PATCH, 3)*PATCH
    edge = RATE if span > PATCH else 0
    window = np.hanning(span+1)[:-1] ** (span//PATCH-1)
    freq = np.fft.rfftfreq(span, 1/RATE)
    keep = (freq >= LOW_HZ) & (freq <= HIGH_HZ)
    last = None
    for start in np.linspace(edge, len(x)-PATCH-edge, count).round().astype(int):
        offset = min(max(0, start - (span-PATCH)//2), len(x)-span)
        if offset != last:
            spectrum = np.fft.rfft(x[offset:offset+span]*window)
            spectrum[~keep] = 0
            filtered = np.fft.irfft(spectrum, n=span)
            last = offset
        region = slice(start-offset, start-offset+PATCH)
        yield start, filtered[region] / window[region]


def extract(x):
    grids = []
    for _, band_signal in filtered_patches(x):
        frames = np.lib.stride_tricks.sliding_window_view(band_signal, FRAME)[::STEP]
        # 先投影再加窗，避免 100 Hz 下方的相邻频点经时频窗扩散到输入。
        p = abs(np.fft.rfft(frames*WINDOW))**2 * (2.0/(FRAME*(WINDOW*WINDOW).sum()))
        powers = np.add.reduceat(p[:, :EDGES[-1]], EDGES[:-1], axis=1)
        grids.append(powers.T)
    return np.array(grids, dtype=np.float32)


def level(powers):
    return 10*np.log10(np.maximum(1e-20, powers.sum(axis=-2).mean(axis=(-2, -1))))
