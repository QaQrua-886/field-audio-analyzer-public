$ErrorActionPreference = "Stop"
$root = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$venv = Join-Path $root ".venv-ml"
$python = Join-Path $venv "Scripts\python.exe"
if (-not (Test-Path -LiteralPath $python)) {
    & py -3.11 -m venv $venv
    if ($LASTEXITCODE -ne 0) { throw "Python 3.11 venv creation failed" }
}
& $python -m pip install --only-binary=:all: --disable-pip-version-check --retries 5 --timeout 60 -r (Join-Path $PSScriptRoot "requirements.txt")
if ($LASTEXITCODE -ne 0) { throw "CPU dependencies failed to install" }
& $python -m pip check
if ($LASTEXITCODE -ne 0) { throw "Broken dependencies" }
& $python (Join-Path $PSScriptRoot "check_cpu.py")
if ($LASTEXITCODE -ne 0) { throw "CPU check failed" }
