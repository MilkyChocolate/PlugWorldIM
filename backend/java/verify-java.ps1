param(
    [string]$Maven = 'mvn',
    [string]$NatsServer = 'nats-server'
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

# Resolve executable paths before Maven changes its working directory.
$mvnPath = (Get-Command -Name $Maven -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$natsPath = (Get-Command -Name $NatsServer -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$target = Join-Path $PSScriptRoot 'target'
$pom = Join-Path $PSScriptRoot 'pom.xml'
$common = @('-B', '-ntp', '-f', $pom, "-Dnats.server=$natsPath", '-DfailIfNoTests=true')

$natsSuites = @('NatsRevocationIT', 'NatsMessageIT', 'NatsMessagePublisherIT')
$selection = (@('*Test') + $natsSuites) -join ','
& $mvnPath @common "-Dtest=$selection" clean verify
if ($LASTEXITCODE -ne 0) { throw "Java verification failed ($LASTEXITCODE)." }

$jars = @(Get-ChildItem -LiteralPath $target -Filter 'plugworldim-server-*.jar' -File)
if ($jars.Count -ne 1) { throw 'Expected exactly one packaged server JAR.' }
$jar = $jars[0].FullName
$digest = (Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash

& $mvnPath @common "-Dpwim.jar=$jar" '-Dtest=PackagedRolesIT' test
if ($LASTEXITCODE -ne 0) { throw "Packaged roles failed ($LASTEXITCODE)." }
if ((Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash -ne $digest) {
    throw 'The server JAR changed during verification.'
}

# Read just the counters. Full Surefire files can include local paths and system properties.
$reports = Join-Path $target 'surefire-reports'
$counts = [ordered]@{}
$total = 0
foreach ($report in Get-ChildItem -LiteralPath $reports -Filter 'TEST-*.xml' -File | Sort-Object Name) {
    [xml]$xml = Get-Content -Raw -Encoding UTF8 -LiteralPath $report.FullName
    $suite = $xml.testsuite
    $name = [string]$suite.name
    $ran = [int]$suite.tests
    if ($ran -le 0 -or [int]$suite.failures -ne 0 -or [int]$suite.errors -ne 0 -or [int]$suite.skipped -ne 0) {
        throw "Suite $name must run with zero failures, errors and skips."
    }
    $counts.Add($name, $ran)
    $total += $ran
}
$requiredSuites = @('AuthPostgresTest', 'RoleAssemblyTest', 'MessageEntryTest',
                    'SyncEntryTest', 'SyncPostgresTest', 'core.im.SyncPagesTest',
                    'CoreOutboxWiringTest', 'PackagedRolesIT') + $natsSuites
foreach ($required in $requiredSuites) {
    if (-not $counts.Contains("io.github.milkychocolate.plugworldim.$required")) {
        throw "Missing required test report for $required."
    }
}
$summary = [ordered]@{
    jar = $jars[0].Name
    sha256 = $digest
    tests = $total
    failures = 0
    errors = 0
    skipped = 0
    suites = $counts
}
$summary | ConvertTo-Json -Depth 3 | Set-Content -Encoding UTF8 -LiteralPath (Join-Path $target 'java-verification.json')
Write-Output "Java verification passed. Tests $total, suites $($counts.Count), SHA-256 $digest."
