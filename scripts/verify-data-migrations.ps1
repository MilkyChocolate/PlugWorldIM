param(
    [switch]$OfflineOnly,
    [string]$Python = 'python'
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$testDirectory = Join-Path $projectRoot 'tests/database'
$testLauncher = @'
import sys, unittest
suite = unittest.defaultTestLoader.discover(sys.argv[1], pattern=sys.argv[2])
result = unittest.TextTestRunner(verbosity=2).run(suite)
if result.testsRun == 0 or result.skipped or not result.wasSuccessful():
    sys.exit(1)
'@

try {
    & $Python -c 'import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)'
    if ($LASTEXITCODE -ne 0) { throw 'Python 3.10 or later is required.' }
    & $Python -c $testLauncher $testDirectory 'test_migration_runner.py'
    if ($LASTEXITCODE -ne 0) { throw 'Offline migration checks failed.' }
    if ($OfflineOnly) {
        Write-Output 'Offline checks passed. PostgreSQL acceptance: NOT_RUN.'
        exit 0
    }
    & $Python -c $testLauncher $testDirectory 'test_migration_runner_postgres.py'
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL acceptance failed or BLOCKED.' }
    & $Python -c $testLauncher $testDirectory 'test_im_migrations_postgres.py'
    if ($LASTEXITCODE -ne 0) { throw 'IM schema acceptance failed or BLOCKED.' }
    Write-Output 'Offline, migration mechanism and IM schema PostgreSQL acceptance passed.'
    exit 0
}
catch {
    Write-Error -ErrorAction Continue $_.Exception.Message
    exit 1
}
