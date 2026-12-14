param([string]$Maven = $env:PWIM_MAVEN, [string]$Psql = $env:PWIM_GROUP_PSQL, [string]$Python = 'python')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$root = Split-Path -Parent $PSScriptRoot
$previousPsql = $env:PWIM_GROUP_PSQL
$previousPython = $env:PWIM_GROUP_PYTHON
try {
    if (-not $Maven) { $Maven = (Get-Command mvn -ErrorAction Stop).Source }
    if (-not $Psql) { $Psql = (Get-Command psql -ErrorAction Stop).Source }
    if (-not (Test-Path -LiteralPath $Maven -PathType Leaf)) { throw 'Maven executable required.' }
    if (-not (Test-Path -LiteralPath $Psql -PathType Leaf)) { throw 'PostgreSQL 16 psql executable required.' }
    & $Python -c 'import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)'
    if ($LASTEXITCODE -ne 0) { throw 'Python 3.10 or later required.' }
    $env:PWIM_GROUP_PSQL = $Psql
    $env:PWIM_GROUP_PYTHON = $Python
    $suites = @('GroupMembersPostgresTest', 'GroupMembersHttpTest')
    $reports = @($suites | ForEach-Object { Join-Path $root "backend/java/target/surefire-reports/TEST-io.github.milkychocolate.plugworldim.$_.xml" })
    foreach ($report in $reports) { if (Test-Path -LiteralPath $report) { Remove-Item -LiteralPath $report } }
    & $Maven -B -f (Join-Path $root 'backend/java/pom.xml') '-Dtest=GroupMembersPostgresTest,GroupMembersHttpTest' test
    if ($LASTEXITCODE -ne 0) { throw 'Group membership PostgreSQL/HTTP verification failed.' }
    $total = 0
    foreach ($report in $reports) {
        if (-not (Test-Path -LiteralPath $report)) { throw "Group membership test report missing: $report" }
        [xml]$result = Get-Content -Raw -LiteralPath $report
        $suite = $result.testsuite
        $tests = [int]$suite.tests; $failures = [int]$suite.failures; $errors = [int]$suite.errors; $skipped = [int]$suite.skipped
        if ($tests -le 0 -or $failures -ne 0 -or $errors -ne 0 -or $skipped -ne 0) { throw 'Each group membership suite must execute real tests with zero failures, errors or skips.' }
        $total += $tests
        Write-Output "$($suite.name): tests=$tests failures=$failures errors=$errors skipped=$skipped; PASS"
    }
    Write-Output "Group membership PostgreSQL/HTTP total: $total; PASS"
    Write-Output 'Explicit HTTP assembly only. Default Core/Gateway registration, HTTPS, NATS, sync consumer and desktop: NOT_RUN (separate integration).'
    exit 0
} catch {
    Write-Error $_ -ErrorAction Continue
    exit 1
} finally {
    $env:PWIM_GROUP_PSQL = $previousPsql
    $env:PWIM_GROUP_PYTHON = $previousPython
}
