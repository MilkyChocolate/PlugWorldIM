param([string]$Python = 'python')
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$launcher = @'
import sys, unittest
suite = unittest.defaultTestLoader.discover(sys.argv[1], pattern='test_database_permissions_postgres.py')
result = unittest.TextTestRunner(verbosity=2).run(suite)
sys.exit(0 if result.testsRun > 0 and not result.skipped and result.wasSuccessful() else 1)
'@
try {
    & $Python -c 'import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)'
    if ($LASTEXITCODE -ne 0) { throw 'Python 3.10 or later is required.' }
    & $Python -c $launcher (Join-Path $projectRoot 'tests/database')
    if ($LASTEXITCODE -ne 0) { throw 'Database permission acceptance failed or BLOCKED.' }
    Write-Output 'PostgreSQL LOGIN identity authorization acceptance passed. Password authentication: NOT_RUN.'
    exit 0
} catch {
    Write-Error -ErrorAction Continue $_.Exception.Message
    exit 1
}
