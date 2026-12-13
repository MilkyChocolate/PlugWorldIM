param([string]$Maven = $env:PWIM_MAVEN, [string]$Psql = $env:PWIM_SOCIAL_PSQL, [string]$Python = 'python')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$root = Split-Path -Parent $PSScriptRoot
$previousPsql = $env:PWIM_SOCIAL_PSQL
$previousPython = $env:PWIM_SOCIAL_PYTHON
try {
    if (-not $Maven) { $Maven = (Get-Command mvn -ErrorAction Stop).Source }
    if (-not $Psql) { $Psql = (Get-Command psql -ErrorAction Stop).Source }
    if (-not (Test-Path -LiteralPath $Maven -PathType Leaf)) { throw 'Maven executable required.' }
    if (-not (Test-Path -LiteralPath $Psql -PathType Leaf)) { throw 'PostgreSQL 16 psql executable required.' }
    & $Python -c 'import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)'
    if ($LASTEXITCODE -ne 0) { throw 'Python 3.10 or later required.' }
    $env:PWIM_SOCIAL_PSQL = $Psql
    $env:PWIM_SOCIAL_PYTHON = $Python
    $report = Join-Path $root 'backend/java/target/surefire-reports/TEST-io.github.milkychocolate.plugworldim.SocialPostgresTest.xml'
    if (Test-Path -LiteralPath $report) { Remove-Item -LiteralPath $report }
    & $Maven -B -f (Join-Path $root 'backend/java/pom.xml') '-Dtest=SocialPostgresTest' test
    if ($LASTEXITCODE -ne 0) { throw 'Social PostgreSQL verification failed.' }
    if (-not (Test-Path -LiteralPath $report)) { throw 'Social test report missing.' }
    [xml]$result = Get-Content -Raw -LiteralPath $report
    $suite = $result.testsuite
    $tests = [int]$suite.tests; $failures = [int]$suite.failures; $errors = [int]$suite.errors; $skipped = [int]$suite.skipped
    if ($tests -le 0 -or $failures -ne 0 -or $errors -ne 0 -or $skipped -ne 0) { throw 'Social suite must execute real tests with zero failures, errors or skips.' }
    Write-Output "Social PostgreSQL: tests=$tests failures=$failures errors=$errors skipped=$skipped; PASS"
    Write-Output 'HTTP/default production registration/NATS/member-event consumer: NOT_RUN (separate integration).'
    exit 0
} catch {
    Write-Error $_ -ErrorAction Continue
    exit 1
} finally {
    $env:PWIM_SOCIAL_PSQL = $previousPsql
    $env:PWIM_SOCIAL_PYTHON = $previousPython
}
