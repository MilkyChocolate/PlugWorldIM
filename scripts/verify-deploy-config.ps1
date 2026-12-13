param([switch]$OfflineOnly)
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    if (-not (Get-Command python -ErrorAction SilentlyContinue)) { throw 'Python 3.10+ is required.' }
    python -c "import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)"
    if ($LASTEXITCODE -ne 0) { throw 'Python 3.10+ is required.' }
    if ($OfflineOnly) { Write-Host 'OfflineOnly: container and TLS acceptance NOT_RUN.' }
    if ($OfflineOnly) { $env:PWIM_DEPLOY_OFFLINE = '1' } else { Remove-Item Env:PWIM_DEPLOY_OFFLINE -ErrorAction SilentlyContinue }
    python tests/deploy/test_deploy_config.py
    if ($LASTEXITCODE -ne 0) { throw 'Deployment verification failed.' }
} finally {
    Remove-Item Env:PWIM_DEPLOY_OFFLINE -ErrorAction SilentlyContinue
    Pop-Location
}
