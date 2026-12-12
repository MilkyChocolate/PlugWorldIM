$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $outputDir = 'backend/java/target/ding-components'
    New-Item -ItemType Directory -Force $outputDir | Out-Null
    $mainDir = 'backend/java/src/main/java/io/github/milkychocolate/plugworldim/core/im'
    $testDir = 'backend/java/src/test/java/io/github/milkychocolate/plugworldim/core/im'
    $components = @('SyncInput', 'Messages', 'SyncCursor', 'SessionOutbox', 'SyncRequest')
    $sources = @()
    foreach ($component in $components) {
        $sources += "$mainDir/$component.java"
        $sources += "$testDir/${component}Test.java"
    }
    javac --release 21 -d $outputDir @sources
    if ($LASTEXITCODE -ne 0) { throw 'Ding component compilation failed' }
    foreach ($component in $components) {
        java -cp $outputDir "io.github.milkychocolate.plugworldim.core.im.${component}Test"
        if ($LASTEXITCODE -ne 0) { throw "$component checks failed" }
    }
} finally { Pop-Location }
