$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $outputDir = 'backend/java/target/sync-input-check'
    New-Item -ItemType Directory -Force $outputDir | Out-Null
    javac --release 21 -d $outputDir `
        backend/java/src/main/java/io/github/milkychocolate/plugworldim/core/im/SyncInput.java `
        backend/java/src/test/java/io/github/milkychocolate/plugworldim/core/im/SyncInputTest.java
    if ($LASTEXITCODE -ne 0) { throw 'SyncInput compilation failed' }
    java -cp $outputDir io.github.milkychocolate.plugworldim.core.im.SyncInputTest
    if ($LASTEXITCODE -ne 0) { throw 'SyncInput checks failed' }
} finally { Pop-Location }
