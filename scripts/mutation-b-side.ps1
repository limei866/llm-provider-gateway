<# 仅在 dist 临时副本中把 finish_reason 映射故意改错，验证契约测试确实发现错误。 #>
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    $scratch = Join-Path $root ("dist/b-mutation-" + [guid]::NewGuid().ToString("N"))
    New-Item -ItemType Directory -Force $scratch | Out-Null
    Copy-Item pom.xml -Destination $scratch
    foreach ($module in "gateway-spi", "gateway-core", "gateway-provider-mock", "gateway-provider-completion",
            "gateway-provider-contract-test", "mock-upstream-server", "gateway-cli") {
        Copy-Item $module -Destination $scratch -Recurse
    }
    Copy-Item config -Destination $scratch -Recurse
    $source = Join-Path $scratch "gateway-provider-completion/src/main/java/io/llmgw/provider/completion/CompletionProvider.java"
    $original = [System.IO.File]::ReadAllText($source)
    $search = 'choice.get("finish_reason").textValue()'
    if (-not $original.Contains($search)) { throw "Expected mutation location missing" }
    try {
        [System.IO.File]::WriteAllText($source, $original.Replace($search, '"done"'))
        & mvn -B -ntp -f "$scratch/pom.xml" -pl gateway-provider-completion -am clean test
        if ($LASTEXITCODE -eq 0) { throw "Mutation was not detected" }
        $reportPath = Join-Path $scratch "gateway-provider-completion/target/surefire-reports/TEST-io.llmgw.provider.completion.CompletionProviderTest.xml"
        [xml]$report = Get-Content -LiteralPath $reportPath -Raw
        $failure = $report.testsuite.testcase | Where-Object {
            $_.name -eq 'successfulCallUsesUnifiedResponse' -and $_.failure
        }
        if (-not $failure) { throw "Failure was not the expected contract assertion" }
    } finally {
        [System.IO.File]::WriteAllText($source, $original)
    }
    & mvn -B -ntp -f "$scratch/pom.xml" -pl gateway-provider-completion -am clean test
    if ($LASTEXITCODE -ne 0) { throw "Restored copy still fails" }
    Write-Host "PASS: finish_reason mutation detected by contract test; restored copy passes"
} finally {
    Pop-Location
}
