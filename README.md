# Field Audio Analyzer · 现场音频分析

用于 Windows 和 Android 的 WAV 分析工具。支持左右声道自动拆分、32 条彩色 FFT 曲线保持、金样对比、时频差异图、缺陷库匹配和现场排查建议。首次启动可通过内置的合成录音练习分析流程。

## 源码使用范围

可用 GitHub 的 **Code → Download ZIP** 下载源码，也可以克隆或 Fork 到自己的账号，在自己的副本中修改。原仓库由所有者维护，不接收外部推送或拉取请求。其他用途须另获授权，详见 [源码使用许可](LICENSE)。

## 目录

| 目录 | 用途 |
| --- | --- |
| app | Android 应用及各端共用的音频处理、对比和项目管理代码 |
| desktop | Windows 桌面应用 |
| [training](training/README.md) | 独立的特征提取与缺陷库服务 |
| [tools/train](tools/train/README.md) | 独立的 CPU 底噪模型、训练、验证与推理脚本 |

本仓库仅提供源码、构建工具和合成测试素材。现场录音、项目库、模型权重与参考谱均未随附。应用自带的金样与缺陷库分析可离线使用，无需部署服务器或安装 Python。Python 模型单独运行。

## 工程结构与自检

Windows 工程使用 JDK 17。Android 工程还需要 Android SDK 37.2。首次执行 Gradle Wrapper 需要下载依赖。在仓库根目录使用 PowerShell，按模块执行相应的测试任务。

~~~powershell
.\gradlew.bat :app:testDebugUnitTest
.\desktop\gradlew.bat -p desktop test
.\desktop\gradlew.bat -p training test
~~~

桌面端及服务端通过相对路径引用 app 中的通用代码。复制项目时请保留完整目录结构。训练和验证需准备自己的数据，模型输出仅供辅助判断。
