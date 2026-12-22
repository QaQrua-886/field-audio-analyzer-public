"""CPU 环境自检。仅使用引导项目的合成差异图，永不落盘正式权重。"""
from pathlib import Path
from tempfile import TemporaryDirectory

import numpy as np
import onnx
import onnxruntime as ort
from PIL import Image
import torch
from torch import nn
import torch.nn.functional as F

FIXTURES = Path(__file__).resolve().parent / "fixtures"


def load_difference(path: Path) -> torch.Tensor:
    """对应 Kotlin diffImagePixels，图像上方是高频，32768 表示零差异或无数据。"""
    with Image.open(path) as img:
        if img.format != "PNG" or img.mode != "I;16" or img.height != 128 or not 1 <= img.width <= 1024:
            raise ValueError(f"Expected an app-generated 16-bit difference PNG: {path}")
        pixels = np.asarray(img, dtype=np.float32)
    db = pixels * (120.0 / 65535.0) - 60.0
    db[pixels == 32768] = 0
    x = torch.from_numpy(db).view(1, 1, 128, -1)
    return F.interpolate(x / 60, (128, 128), mode="bilinear", align_corners=False)


def main() -> None:
    if torch.version.cuda is not None:
        raise RuntimeError("This environment requires the CPU build of PyTorch.")
    torch.set_num_threads(2)
    torch.manual_seed(886)
    x = torch.cat([load_difference(FIXTURES / name) for name in ("L.png", "R.png")])
    peaks = x[:, 0].mean(dim=2).argmax(dim=1).tolist()
    if not peaks[0] > 64 > peaks[1]:
        raise ValueError(f"Unexpected frequency orientation or fixture labels: {peaks}")
    # 仅测试反向传播和跨运行时一致性，合成数据不用于估计准确率。
    probe = nn.Sequential(nn.Conv2d(1, 4, 5, stride=2, padding=2), nn.ReLU(),
                          nn.MaxPool2d(4), nn.Conv2d(4, 8, 3, padding=1),
                          nn.ReLU(), nn.AvgPool2d(4), nn.Flatten(), nn.Linear(128, 2))
    optimizer = torch.optim.SGD(probe.parameters(), lr=0.01)
    before = probe[0].weight.detach().clone()
    loss = F.cross_entropy(probe(x), torch.tensor([0, 1]))
    loss.backward()
    optimizer.step()
    if not torch.isfinite(loss) or torch.equal(before, probe[0].weight):
        raise RuntimeError("CPU optimizer failed")
    probe.eval()
    with TemporaryDirectory(prefix="faa-check-") as tmp, torch.no_grad():
        model = Path(tmp) / "probe.onnx"
        torch.onnx.export(probe, x, str(model), opset_version=17, dynamo=False,
                          input_names=["diff"], output_names=["scores"],
                          dynamic_axes={"diff": {0: "batch"}, "scores": {0: "batch"}})
        onnx.checker.check_model(str(model))
        options = ort.SessionOptions()
        options.intra_op_num_threads = 2
        session = ort.InferenceSession(str(model), options, providers=["CPUExecutionProvider"])
        error = 0.0
        for batch in (x[:1], x):
            expected = probe(batch).numpy()
            actual = session.run(None, {"diff": batch.numpy()})[0]
            np.testing.assert_allclose(actual, expected, rtol=1e-4, atol=1e-5, equal_nan=False)
            error = max(error, float(np.abs(actual - expected).max()))
    print(f"PASS | PyTorch {torch.__version__} | ONNX {onnx.__version__} | ORT {ort.__version__}")
    print(f"2 synthetic PNGs | CPU gradient update | ONNX max abs error {error:.3g} | no weights saved")


if __name__ == "__main__":
    main()
