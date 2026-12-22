# CPU 底噪分析

独立于图形界面的 Python 工具。使用 Windows x64、Python 3.11 和 CPU 版 PyTorch。项目根目录下执行 `.\tools\train\setup.ps1` 建立独立环境。自检用的两个 PNG 来自程序内置的合成演示。

## 自备数据

- 将 48 kHz、24 位整数 PCM 的单声道或双声道 WAV 按 `训练库/良品/组名/文件.wav` 和 `训练库/不良/组名/文件.wav` 存放。每段至少两秒，同一标签下文件名不能重复。
- 每个组代表一次独立采集批次。两个标签下使用对应的组名。不同组要来自独立样品，重复录音、同一产品的不同片段不要跨组。左右声道会分别提取，但沿用同一目录标签和分组。两路标签不同时先拆成单声道并分别标注。
- 至少两组，每组均含两类。留出任一组后，余下训练集至少有三条良品声道。在达到良品参考电平的训练声道中，两类都应有样本。先核对数据，再生成清单。
- 训练产物位于 `tools/train/runs/model`，参考谱位于 `tools/train/runs/review`。换批次前将原 runs 目录整体另存备份。准备脚本拒绝覆盖已有 model 目录。

## 顺序

在项目根目录运行。最后一行的输入路径替换为自己的待测文件。

~~~powershell
$python = ".\.venv-ml\Scripts\python.exe"
& $python tools\train\prepare.py
& $python tools\train\train_noise.py
& $python tools\train\validate_peaks.py
& $python tools\train\predict_noise.py ".\input.wav" --csv ".\result.csv"
~~~

准备脚本逐样点拆分，训练脚本按组留出验证并导出 ONNX，验证脚本计算参考谱。推理时使用同批模型和参考谱。100 Hz 至 20 kHz 范围内，先检查无带内信号及低电平，再结合本声道局部尖峰和起始频点抬升给出逐路结果。阈值应按项目独立验证。请勿上传原始录音、特征库、输出报告或密钥。
