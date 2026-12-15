param([string]$Python = 'python')
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    & $Python -c "import sys, jsonschema; from websockets.sync.client import connect; assert sys.version_info >= (3,10)"
    if ($LASTEXITCODE -ne 0) { throw 'BLOCKED: Python 3.10+ and tests/http/requirements.txt dependencies are required.' }
    & $Python tests/http/test_contracts.py
    if ($LASTEXITCODE -ne 0) { throw 'HTTP contract/resource checks failed.' }
    & $Python tests/http/test_https_integration.py
    if ($LASTEXITCODE -ne 0) { throw 'HTTP integration failed; do not mark acceptance complete.' }
} finally {
    Pop-Location
}
