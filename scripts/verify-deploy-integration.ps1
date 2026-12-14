param([string]$Python = 'python')
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    & $Python -c "import sys; from websockets.sync.client import connect; assert sys.version_info >= (3,10)"
    if ($LASTEXITCODE -ne 0) { throw 'BLOCKED: Python 3.10+ and websockets with sync.client are required.' }
    & $Python tests/deploy/test_deploy_integration.py
    if ($LASTEXITCODE -ne 0) { throw 'Deployment integration failed; do not mark acceptance complete.' }
} finally {
    Pop-Location
}
