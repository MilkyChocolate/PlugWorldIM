param([string]$MavenCommand = 'mvn', [string]$MavenRepository = '')
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $arguments = @('-B', '-f', 'backend/java/pom.xml', '-Dtest=OutboxPostgresTest,OutboxAuthPostgresTest,DingComponentsTest,RevocationPollingLifecycleTest', '-DfailIfNoTests=true', 'test')
    if ($MavenRepository) { $arguments += "-Dmaven.repo.local=$MavenRepository" }
    & $MavenCommand @arguments
    if ($LASTEXITCODE -ne 0) { throw 'Outbox verification failed' }
    $testCount = 0
    foreach ($name in @('OutboxPostgresTest', 'OutboxAuthPostgresTest', 'DingComponentsTest', 'core.im.RevocationPollingLifecycleTest')) {
        $report = "backend/java/target/surefire-reports/TEST-io.github.milkychocolate.plugworldim.$name.xml"
        [xml]$result = Get-Content -Raw -LiteralPath $report
        $suite = $result.testsuite
        if ([int]$suite.tests -lt 1 -or [int]$suite.failures -ne 0 -or [int]$suite.errors -ne 0 -or [int]$suite.skipped -ne 0) {
            throw "Incomplete or failed test suite: $name"
        }
        $testCount += [int]$suite.tests
    }
    Write-Output "Outbox verification passed: $testCount JUnit tests, no skips."
} finally { Pop-Location }
