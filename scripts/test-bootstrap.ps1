# Isolated fault injection. Copies only Git-visible files, never private input.
[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$sourceRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$testRoot = Join-Path ([IO.Path]::GetTempPath()) ('PlugWorldIM-bootstrap-' + [Guid]::NewGuid().ToString('N'))
$hostExe = (Get-Process -Id $PID).Path
$utf8 = New-Object Text.UTF8Encoding($false)
$caseCount = 0

function Invoke-TestGit {
    param([string[]]$GitArgs)
    $safeRoot = $testRoot.Replace('\', '/')
    & git -c "safe.directory=$safeRoot" -C $testRoot @GitArgs | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Isolated Git command failed: $($GitArgs -join ' ')" }
}

function Assert-Verification {
    param([string]$Case, [int]$ExpectedCode, [string]$ExpectedText)
    $ErrorActionPreference = 'Continue'
    $output = @(& $hostExe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $testRoot 'scripts/verify-bootstrap.ps1') 2>&1)
    $code = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    $combined = $output -join "`n"
    if ($code -ne $ExpectedCode -or $combined -notmatch [regex]::Escape($ExpectedText)) {
        throw "${Case}: expected exit $ExpectedCode and '$ExpectedText'; actual exit $code`: $combined"
    }
    $script:caseCount++
    Write-Output "PASS $Case : exit=$code; $ExpectedText"
}

function Test-TextMutation {
    param([string]$Case, [string]$Path, [string]$Append, [string]$ExpectedText)
    $fullPath = Join-Path $testRoot $Path
    $original = [IO.File]::ReadAllBytes($fullPath)
    try {
        [IO.File]::AppendAllText($fullPath, "`n$Append`n", $utf8)
        Assert-Verification -Case $Case -ExpectedCode 1 -ExpectedText $ExpectedText
    }
    finally { [IO.File]::WriteAllBytes($fullPath, $original) }
}

try {
    New-Item -ItemType Directory -Path $testRoot | Out-Null
    $safeSource = $sourceRoot.Replace('\', '/')
    $files = @(& git -c "safe.directory=$safeSource" -c core.quotepath=false -C $sourceRoot ls-files --cached --others --exclude-standard) | Select-Object -Unique
    if ($LASTEXITCODE -ne 0) { throw 'Cannot enumerate public inputs' }
    foreach ($path in $files) {
        if ([IO.Path]::GetFileName($path) -eq 'PlugWorldIM-MIGRATION-SUPPLEMENT.md') { throw 'Private input must not be copied' }
        $destination = Join-Path $testRoot $path
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $destination) | Out-Null
        Copy-Item -LiteralPath (Join-Path $sourceRoot $path) -Destination $destination
    }
    Invoke-TestGit -GitArgs @('init', '--quiet', '--initial-branch=main')
    Invoke-TestGit -GitArgs @('add', '--all')
    Assert-Verification -Case 'isolated baseline' -ExpectedCode 0 -ExpectedText 'Bootstrap verification passed'

    $requiredPath = Join-Path $testRoot 'docs/scope.md'
    $original = [IO.File]::ReadAllBytes($requiredPath)
    try {
        Remove-Item -LiteralPath $requiredPath
        Assert-Verification -Case 'missing required file' -ExpectedCode 1 -ExpectedText 'Missing required file: docs/scope.md'
        [IO.File]::WriteAllText($requiredPath, " `n", $utf8)
        Assert-Verification -Case 'whitespace-only file' -ExpectedCode 1 -ExpectedText 'Empty required file: docs/scope.md'
    }
    finally { [IO.File]::WriteAllBytes($requiredPath, $original) }

    Test-TextMutation -Case 'duplicate task ID' -Path 'docs/tasks.md' -Append '| PW-00 | duplicate |' -ExpectedText 'PW-00 must have exactly one table row (found 2)'
    Test-TextMutation -Case 'duplicate acceptance ID' -Path 'docs/acceptance.md' -Append '| AT-06 | duplicate |' -ExpectedText 'AT-06 must have exactly one table row (found 2)'
    Test-TextMutation -Case 'broken inline link' -Path 'README.md' -Append '[broken](docs/does-not-exist.md)' -ExpectedText 'broken relative link'
    Test-TextMutation -Case 'broken reference link' -Path 'README.md' -Append "[broken][fault]`n`n[fault]: docs/does-not-exist.md" -ExpectedText 'broken relative link'
    Test-TextMutation -Case 'undefined reference' -Path 'README.md' -Append '[broken][undefined-fault]' -ExpectedText 'undefined Markdown reference'
    Test-TextMutation -Case 'missing anchor' -Path 'README.md' -Append '[broken](docs/scope.md#does-not-exist)' -ExpectedText 'missing Markdown anchor'
    Test-TextMutation -Case 'repository escape' -Path 'README.md' -Append '[outside](../outside.md)' -ExpectedText 'relative link escapes repository'

    # Dummy values only; never use real local config or source input.
    foreach ($name in @('.env', 'PlugWorldIM-MIGRATION-SUPPLEMENT.md')) {
        $dummyPath = Join-Path $testRoot $name
        [IO.File]::WriteAllText($dummyPath, 'FAULT_INJECTION_DUMMY_ONLY', $utf8)
        Invoke-TestGit -GitArgs @('add', '-f', '--', $name)
        Assert-Verification -Case "force-staged $name" -ExpectedCode 1 -ExpectedText "Prohibited indexed path: $name"
        Invoke-TestGit -GitArgs @('rm', '--cached', '--', $name)
        Remove-Item -LiteralPath $dummyPath
    }
    foreach ($name in @('.env.example', 'package-lock.json', 'Cargo.lock')) {
        [IO.File]::WriteAllText((Join-Path $testRoot $name), 'NON_SECRET_FIXTURE', $utf8)
        Invoke-TestGit -GitArgs @('add', '--', $name)
    }
    Assert-Verification -Case 'examples and lockfiles allowed' -ExpectedCode 0 -ExpectedText 'Bootstrap verification passed'
    Assert-Verification -Case 'restored complete input' -ExpectedCode 0 -ExpectedText 'Bootstrap verification passed'

    # The temporary commit uses an explicit synthetic fixture identity only.
    Invoke-TestGit -GitArgs @('-c', 'user.name=Bootstrap Test Fixture', '-c', 'user.email=fixture@example.invalid', '-c', 'commit.gpgsign=false', 'commit', '--quiet', '-m', 'test fixture')
    $cleanRoot = Join-Path $testRoot 'clean-checkout'
    & git clone --quiet --no-local $testRoot $cleanRoot
    if ($LASTEXITCODE -ne 0) { throw 'Clean local clone failed' }
    if (Test-Path -LiteralPath (Join-Path $cleanRoot 'PlugWorldIM-MIGRATION-SUPPLEMENT.md')) { throw 'Private input present in clean checkout' }
    $savedRoot = $testRoot
    try {
        $testRoot = $cleanRoot
        Assert-Verification -Case 'clean local checkout without private input' -ExpectedCode 0 -ExpectedText 'Bootstrap verification passed'
    }
    finally { $testRoot = $savedRoot }
    Write-Output "All $caseCount isolated checks passed. Temporary fixture retained at: $testRoot"
    exit 0
}
catch {
    [Console]::Error.WriteLine("Self-test failed: $($_.Exception.Message)")
    [Console]::Error.WriteLine("Temporary fixture retained at: $testRoot")
    exit 1
}
