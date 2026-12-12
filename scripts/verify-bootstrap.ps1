# Compatible with Windows PowerShell 5.1 and PowerShell 7; no product inputs.
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$problems = New-Object 'System.Collections.Generic.List[string]'

function Invoke-RepoGit {
    param([string[]]$GitArgs)
    $gitSafeRoot = $repoRoot.Replace('\', '/')
    $result = @(& git -c "safe.directory=$gitSafeRoot" -c core.quotepath=false -C $repoRoot @GitArgs 2>&1)
    if ($LASTEXITCODE -ne 0) { throw "Git failed: $($GitArgs -join ' ')" }
    return $result
}

function Read-RepoText {
    param([string]$Path)
    return [IO.File]::ReadAllText((Join-Path $repoRoot $Path), [Text.Encoding]::UTF8)
}

function Test-TableIds {
    param([string]$Path, [string]$Prefix, [int]$First, [int]$Last)
    if (-not (Test-Path -LiteralPath (Join-Path $repoRoot $Path) -PathType Leaf)) { return }
    $content = Read-RepoText $Path
    # Count the first cell of real table rows, never mentions in prose or fences.
    $content = [regex]::Replace($content, '(?ms)^\s*```[^\r\n]*\r?\n.*?^\s*```[^\r\n]*$', '')
    $rows = [regex]::Matches($content, ('(?m)^\s*\|\s*(' + $Prefix + '-\d+)\s*\|'))
    for ($i = $First; $i -le $Last; $i++) {
        $id = '{0}-{1:00}' -f $Prefix, $i
        $count = @($rows | Where-Object { $_.Groups[1].Value -eq $id }).Count
        if ($count -ne 1) { $problems.Add("${Path}: $id must have exactly one table row (found $count)") }
    }
    foreach ($row in $rows) {
        $number = [int]($row.Groups[1].Value -replace '^.*-', '')
        if ($number -lt $First -or $number -gt $Last) { $problems.Add("${Path}: unexpected ID $($row.Groups[1].Value)") }
    }
}

function Test-LinkTarget {
    param([string]$From, [string]$Target)
    $targetValue = $Target.Trim()
    if ($targetValue.StartsWith('<') -and $targetValue.EndsWith('>')) { $targetValue = $targetValue.Substring(1, $targetValue.Length - 2) }
    if (-not $targetValue) { $problems.Add("${From}: empty Markdown link"); return }
    if ($targetValue -match '^[A-Za-z][A-Za-z0-9+.-]*:') {
        if ($targetValue -match '^(?:file:|[A-Za-z]:[\\/])') { $problems.Add("${From}: machine-local link is prohibited") }
        return
    }
    if ($targetValue.StartsWith('//')) { return }
    $targetParts = $targetValue -split '#', 2
    $pathPart = [Uri]::UnescapeDataString(($targetParts[0] -split '\?', 2)[0])
    $fromPath = Join-Path $repoRoot $From
    if (-not $pathPart) { $resolved = $fromPath }
    elseif ($pathPart.StartsWith('/')) { $resolved = [IO.Path]::GetFullPath((Join-Path $repoRoot $pathPart.TrimStart('/'))) }
    else { $resolved = [IO.Path]::GetFullPath((Join-Path (Split-Path -Parent $fromPath) $pathPart)) }
    $rootPrefix = $repoRoot.TrimEnd([char[]]'\/') + [IO.Path]::DirectorySeparatorChar
    if ($resolved -ne $repoRoot -and -not $resolved.StartsWith($rootPrefix, [StringComparison]::OrdinalIgnoreCase)) {
        $problems.Add("${From}: relative link escapes repository"); return
    }
    if (-not (Test-Path -LiteralPath $resolved)) { $problems.Add("${From}: broken relative link: $targetValue"); return }
    # Check fragments for Markdown headings and explicit HTML anchors.
    if ($targetParts.Count -gt 1 -and $targetParts[1] -and [IO.Path]::GetExtension($resolved) -eq '.md') {
        $fragment = [Uri]::UnescapeDataString($targetParts[1])
        $destination = [IO.File]::ReadAllText($resolved, [Text.Encoding]::UTF8)
        $anchors = New-Object 'System.Collections.Generic.List[string]'
        foreach ($heading in [regex]::Matches($destination, '(?m)^#{1,6}\s+(.+?)\s*#*\s*$')) {
            $slug = $heading.Groups[1].Value.ToLowerInvariant() -replace '[^\p{L}\p{N}\p{M}_\-\s]', '' -replace '\s', '-'
            $base = $slug
            $suffix = 0
            while ($anchors.Contains($slug)) { $suffix++; $slug = "$base-$suffix" }
            $anchors.Add($slug)
        }
        foreach ($anchor in [regex]::Matches($destination, '(?i)\b(?:id|name)=["'']([^"'']+)["'']')) { $anchors.Add($anchor.Groups[1].Value) }
        if (-not $anchors.Contains($fragment)) { $problems.Add("${From}: missing Markdown anchor: $targetValue") }
    }
}

try {
    $actualRoot = [string](Invoke-RepoGit -GitArgs @('rev-parse', '--show-toplevel'))
    if ([IO.Path]::GetFullPath($actualRoot) -ne $repoRoot) { throw 'Script is not in the repository root/scripts directory' }
    $required = @(
        'README.md', 'AGENTS.md', '.gitignore', '.gitattributes', '.editorconfig',
        '.github/ISSUE_TEMPLATE/task.md', '.github/pull_request_template.md', '.github/workflows/bootstrap.yml',
        'docs/scope.md', 'docs/tasks.md', 'docs/teamwork.md', 'docs/acceptance.md', 'docs/ai4se/README.md',
        'docs/inventory.md', 'docs/bootstrap-validation.md', 'scripts/verify-bootstrap.ps1', 'scripts/test-bootstrap.ps1'
    )
    foreach ($path in $required) {
        $fullPath = Join-Path $repoRoot $path
        if (-not (Test-Path -LiteralPath $fullPath -PathType Leaf)) { $problems.Add("Missing required file: $path"); continue }
        if ([string]::IsNullOrWhiteSpace((Read-RepoText $path))) { $problems.Add("Empty required file: $path") }
    }
    Test-TableIds -Path 'docs/tasks.md' -Prefix 'PW' -First 0 -Last 10
    Test-TableIds -Path 'docs/acceptance.md' -Prefix 'AT' -First 1 -Last 6

    $indexed = @(Invoke-RepoGit -GitArgs @('ls-files', '--cached'))
    foreach ($path in $indexed) {
        $normalized = ([string]$path).Replace('\', '/')
        $example = $normalized -match '(?:\.example|\.sample)$'
        $forbidden = $normalized -match '(?i)(^|/)(node_modules|target|dist|build|coverage|\.cache|\.venv|__pycache__|\.idea|\.vscode|\.git|\.aws|\.codex|\.agents|secrets|private)(/|$)'
        $forbidden = $forbidden -or $normalized -match '(?i)(^|/)PlugWorldIM-MIGRATION-SUPPLEMENT\.md$'
        $forbidden = $forbidden -or $normalized -match '(?i)(^|/)(id_rsa[^/]*|id_ed25519[^/]*)$'
        $forbidden = $forbidden -or $normalized -match '(?i)\.(pem|key|p12|pfx|jks|keystore|crt|cer|db|sqlite\d*|dump|bak|exe|msi|zip|log|tmp)(?:-wal|-shm|-journal)?$'
        if (-not $example) {
            $forbidden = $forbidden -or $normalized -match '(?i)(^|/)\.env(?:\.[^/]*)?$|\.local(?:\.[^/]*)?$'
        }
        if ($forbidden) { $problems.Add("Prohibited indexed path: $normalized") }
    }

    $visibleFiles = @(Invoke-RepoGit -GitArgs @('ls-files', '--cached', '--others', '--exclude-standard')) | Select-Object -Unique
    foreach ($path in $visibleFiles) {
        if ([IO.Path]::GetExtension($path) -ne '.md' -or -not (Test-Path -LiteralPath (Join-Path $repoRoot $path) -PathType Leaf)) { continue }
        # Never read the private source file, even if mistakenly force-staged.
        if ([IO.Path]::GetFileName($path) -eq 'PlugWorldIM-MIGRATION-SUPPLEMENT.md') { continue }
        $markdown = Read-RepoText $path
        $markdown = [regex]::Replace($markdown, '(?ms)^\s*(`{3,}|~{3,})[^\r\n]*\r?\n.*?^\s*\1\s*$', '')
        $markdown = [regex]::Replace($markdown, '`[^`\r\n]*`', '')
        foreach ($link in [regex]::Matches($markdown, '!?\[[^\]\r\n]*\]\(\s*(<[^>]+>|[^\s)]+)(?:\s+"[^"]*")?\s*\)')) {
            Test-LinkTarget -From $path -Target $link.Groups[1].Value
        }
        $references = @{}
        foreach ($definition in [regex]::Matches($markdown, '(?m)^\s{0,3}\[([^\]]+)\]:\s*(<[^>]+>|\S+)')) {
            $references[$definition.Groups[1].Value.ToLowerInvariant()] = $true
            Test-LinkTarget -From $path -Target $definition.Groups[2].Value
        }
        foreach ($reference in [regex]::Matches($markdown, '!?\[([^\]\r\n]+)\]\[([^\]\r\n]*)\]')) {
            $label = $reference.Groups[2].Value
            if (-not $label) { $label = $reference.Groups[1].Value }
            if (-not $references.ContainsKey($label.ToLowerInvariant())) { $problems.Add("${path}: undefined Markdown reference: $label") }
        }
    }
    if ($problems.Count -gt 0) {
        foreach ($problem in $problems) { [Console]::Error.WriteLine("ERROR: $problem") }
        [Console]::Error.WriteLine("Bootstrap verification failed: $($problems.Count) problem(s).")
        exit 1
    }
    Write-Output "Bootstrap verification passed: $($required.Count) required files, PW-00..10, AT-01..06, Markdown links, $($indexed.Count) indexed paths."
    exit 0
}
catch {
    [Console]::Error.WriteLine("Bootstrap verification error: $($_.Exception.Message)")
    exit 1
}
