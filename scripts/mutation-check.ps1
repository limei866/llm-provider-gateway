$ErrorActionPreference = "Stop"
Set-Location (Split-Path $PSScriptRoot -Parent)
$scratch = Join-Path "dist" ("mutation-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force $scratch | Out-Null
Copy-Item gateway-spi,gateway-core -Destination $scratch -Recurse
$parent = [System.IO.File]::ReadAllText((Join-Path $PWD "pom.xml"))
$parent = [regex]::Replace($parent, '(?s)<modules>.*?</modules>', '<modules><module>gateway-spi</module><module>gateway-core</module></modules>')
[System.IO.File]::WriteAllText((Join-Path $scratch "pom.xml"), $parent)
$source = Join-Path $scratch "gateway-core/src/main/java/io/llmgw/core/config/ConfigLoader.java"
$original = [System.IO.File]::ReadAllText($source)
try {
    [System.IO.File]::WriteAllText($source, $original.Replace('timeoutMs <= 0', 'timeoutMs < 0'))
    & mvn -B -ntp -f "$scratch/pom.xml" clean test '-Dtest=ConfigLoaderTest' '-Dsurefire.failIfNoSpecifiedTests=false'
    if ($LASTEXITCODE -eq 0) { throw "Mutation was not detected" }
    $reportPath = Join-Path $scratch "gateway-core/target/surefire-reports/TEST-io.llmgw.core.config.ConfigLoaderTest.xml"
    if (-not (Test-Path $reportPath)) { throw "No test report: failure was not confirmed as a test failure" }
    [xml]$report = Get-Content -LiteralPath $reportPath -Raw
    $failedCase = $report.testsuite.testcase | Where-Object { $_.name -eq 'nonPositiveTimeout_isRejected' -and $_.failure }
    if (-not $failedCase) { throw "Expected boundary test did not fail" }
} finally {
    [System.IO.File]::WriteAllText($source, $original)
}
& mvn -B -ntp -f "$scratch/pom.xml" clean test '-Dtest=ConfigLoaderTest' '-Dsurefire.failIfNoSpecifiedTests=false'
if ($LASTEXITCODE -ne 0) { throw "Restored copy still fails" }
Write-Host "Mutation detected; restored copy passes. Production source was never changed."
