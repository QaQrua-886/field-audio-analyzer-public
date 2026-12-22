"""按基础模型固定分组复算尖峰、连续抬升和实际部署回放。"""
import csv
import json
import numpy as np
from field_audio import read_mono, write_csv
from local_review import db, measure
from noise_input import OUT
from peak_review import DEST, WIDTH, calibrate, assess, combine


def load(name):
    with (OUT/name).open(encoding="utf-8-sig") as stream:
        return list(csv.DictReader(stream))


def validate():
    DEST.mkdir(exist_ok=True)
    rows = load("分组验证.csv")
    replay = {r["文件"]: r["回放结果"] for r in load("全量模型回放.csv")}
    features = [measure(read_mono(OUT/r["文件"])) for r in rows]
    normals = [m for r, m in zip(rows, features) if r["标签"]=="良品"]
    full = calibrate(normals)
    np.savez(DEST/"review.npz", **full)
    refs = {k: calibrate([m for r,m in zip(rows,features) if r["标签"]=="良品" and r["折"]!=k])
            for k in sorted({r["折"] for r in rows})}
    output, all_peaks, chart = [], [], {}
    for r,m in zip(rows,features):
        ref = refs[r["折"]]
        a = assess(m,ref)
        f = assess(m,full)
        file = r["文件"]
        final = combine(r["本轮判定"],a)
        top = a["peaks"][0] if a["peaks"] else None
        row = dict(文件=file, 标签=r["标签"], 折=r["折"], 基础模型=r["本轮判定"], 分组判定=final,
                   起点100Hz差值dB=round(a["first"],3), 抬升末点Hz=a["end"] or "",
                   最强峰起点Hz=top["start"] if top else "", 峰宽Hz=WIDTH, 单侧宽度Hz=top["side"] if top else "",
                   峰高dB=round(top["rise"],5) if top else "", 超过3dB="是" if a["bad"] else "否",
                   触发项="、".join(a["hits"]), 全量回放=combine(replay[file],f),
                   回放100Hz差值dB=round(f["first"],3), 回放末点Hz=f["end"] or "")
        output.append(row)
        for peak in a["peaks"]:
            if peak["bad"]:
                all_peaks.append(dict(文件=file, 起点Hz=peak["start"], 右边界Hz=peak["start"]+WIDTH,
                    两侧各取Hz=peak["side"], 峰内平均dB=peak["peak_db"], 左均值dB=peak["left_db"],
                    右均值dB=peak["right_db"], 双侧平均dB=peak["avg_db"], 峰高dB=peak["rise"]))
        if r["结果"]!="正确" or final!=r["本轮判定"]:
            print(file, final, row["触发项"],flush=True)
            chart[file] = dict(row=row, p=db(m["spectrum"][:301]).round(4).tolist(),
                               ref=db(ref["good_power"][:301]).round(4).tolist(), peak=top)
    write_csv(DEST/"逐条判定.csv",output)
    if all_peaks:
        write_csv(DEST/"超限尖峰.csv",all_peaks)
    (DEST/"频谱对照.json").write_text(json.dumps(chart,ensure_ascii=False),encoding="utf8")


if __name__=="__main__":
    validate()
