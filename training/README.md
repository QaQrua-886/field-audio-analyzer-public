# 现场音频分析训练服务

供单个团队在受控网络内使用，Java 17。与 Android、Windows 直接编译同一份金样、特征、图像匹配和排查建议代码。人工标注样本写入项目后即可参与下次匹配。每次对比前先取库快照，训练请求返回的是本次入库前的推断。未内置 CNN，不依赖外部 AI 服务。

## 启动

从源码构建，在仓库根目录用 PowerShell 运行以下命令。

    .\desktop\gradlew.bat -p training test distZip

解压 field-audio-training.zip，在解压后的 field-audio-training 目录下运行。首次启动用随机令牌，正式部署请由部署环境提供固定的 FAA_TOKEN。每个实例使用单独的数据目录。

    $env:FAA_TOKEN = [guid]::NewGuid().ToString("N")
    $env:FAA_DATA_DIR = Join-Path $HOME "field-audio-training-data"
    .\bin\field-audio-training.bat

Linux 启动脚本为 bin/field-audio-training，需同样设置环境变量。默认仅监听 127.0.0.1，端口 8787。FAA_HOST、FAA_PORT 可调整。仅供可信调用方使用，所有项目共用同一个令牌。跨机使用时请在前端配置 HTTPS、访问控制、上传限额和超时。实例串行处理请求，请勿让多个实例共写一个目录。

## 用法

示例使用 Python 3 标准库，在设置好同一 FAA_TOKEN 的另一个终端运行。把示例文件名换成实际路径。先用一致的测试序列录制 OK 金样，再提供标注过的异常样本。第二条独立 OK 录音可以作为正常类别加入训练库。

    import os, json, urllib.request, urllib.parse
    from pathlib import Path
    def call(method, action, wav=None, **options):
        query = urllib.parse.urlencode(dict(project="工位A", **options))
        url = "http://127.0.0.1:8787/v1/" + action + "?" + query
        req = urllib.request.Request(url, data=Path(wav).read_bytes() if wav else None,
            headers={"Authorization": "Bearer " + os.environ["FAA_TOKEN"]}, method=method)
        with urllib.request.urlopen(req, timeout=180) as res:
            return res.read() if action == "export" else json.load(res)
    call("PUT", "project", hz="20,250,4000,20000")
    call("POST", "golden", "ok.wav", file="ok.wav")
    call("POST", "train", "ok2.wav", label="OK", file="ok2.wav")
    for name, label in [("low.wav","低频异常"),("mid.wav","中频泄漏"),("high.wav","高频干扰")]:
        call("POST", "train", name, label=label, file=name)
    print(call("GET", "project"))
    print(call("POST", "analyze", "new.wav", file="new.wav"))
    Path("工位A.faproj.zip").write_bytes(call("GET", "export"))

## 接口约定

每个请求都通过 Authorization 请求头提供 Bearer 令牌，并用 project 参数指定项目名。文件请求的正文为原始 WAV 字节，单次最多 256 MiB、10 分钟、8–192 kHz，单声道或双声道。file 参数为可选显示名称。双声道默认两路分别处理。训练标签不同时分两次请求，分别传 side=L 和 side=R。上传文件处理完即清理，金样指纹、特征、差异图与文件名保存在数据目录。服务异常退出时系统临时目录可能有待清理的上传文件。

| 方法与路径 | 作用 |
|---|---|
| PUT /v1/project | 创建或更新项目。hz 为四个严格递增的整数，20 至 20000 Hz。省略时保留已有设置 |
| GET /v1/project | 返回项目频段、可用金样和样本数 |
| POST /v1/golden | 登记金样。各声道分别校验，若部分被拒返回 422，按 results 核对，成功声道仍保留 |
| POST /v1/train | label 必填，OK 表示无缺陷，其他名称自动建类。每次调用都会新增样本，请避免重复提交 |
| POST /v1/analyze | 仅推理，results 按声道返回结论、特征候选 candidates、图像匹配 image、现场排查 checks、注意事项 caution |
| GET /v1/export | 导出项目包，可在手机或电脑中导入。超过 2000 个附件或解包超过 1 GiB 时客户端会拒绝，建议按工位拆项目 |

相似度仅表示与参考样本的接近程度。每类一条样本时先验证数据通路，建议为每类增加不同批次和现场条件的样本，另留独立录音评估。不要把同一录音的左右声道或不同片段分到训练集和验收集。频段提示来自测量证据，无法单独确认设备故障。
