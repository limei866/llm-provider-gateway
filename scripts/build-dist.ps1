<#
.SYNOPSIS
    构建可直接运行的 dist/ 目录：启动脚本、shaded CLI jar、配置和插件槽位。
.DESCRIPTION
    先执行 Maven package 构建，再把 bin/、shaded CLI jar、config/gateway.yml 以及补全扩展
    （已构建时）复制到 dist/。启动脚本会把 -Dapp.home 设为 dist 根目录，这样相对的
    pluginsDir 就解析到发行包旁边，而不是当前目录。
#>
[CmdletBinding()]
param(
    [string]$DistDir
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$root = Split-Path -Parent $PSScriptRoot
if (-not $DistDir) {
    $DistDir = Join-Path $root "dist"
}

function Test-ProviderJar([string]$Path) {
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($Path)
        try {
            return $null -ne $zip.GetEntry("META-INF/services/io.llmgw.spi.LlmProvider")
        } finally {
            $zip.Dispose()
        }
    } catch {
        return $false
    }
}

Push-Location $root
try {
    Write-Host "building modules"
    mvn -B -ntp -DskipTests package
    if ($LASTEXITCODE -ne 0) {
        throw "mvn package failed with exit code $LASTEXITCODE"
    }

    if (Test-Path $DistDir) {
        Remove-Item -Recurse -Force $DistDir
    }
    foreach ($dir in "bin", "lib", "plugins", "config", "samples") {
        New-Item -ItemType Directory -Path (Join-Path $DistDir $dir) | Out-Null
    }

    Copy-Item (Join-Path $root "bin\gateway.cmd") (Join-Path $DistDir "bin")
    Copy-Item (Join-Path $root "bin\gateway.sh") (Join-Path $DistDir "bin")
    Copy-Item (Join-Path $root "bin\upstream.cmd") (Join-Path $DistDir "bin")
    Copy-Item (Join-Path $root "gateway-cli\target\gateway-cli-0.1.0-all.jar") (Join-Path $DistDir "lib")
    Copy-Item (Join-Path $root "mock-upstream-server\target\mock-upstream-server-0.1.0.jar") `
        (Join-Path $DistDir "lib")
    Copy-Item (Join-Path $root "config\gateway.yml") (Join-Path $DistDir "config")

    $extension = Join-Path $root "gateway-provider-completion\target\gateway-provider-completion-0.1.0.jar"
    if ((Test-Path $extension) -and (Test-ProviderJar $extension)) {
        Copy-Item $extension (Join-Path $DistDir "plugins")
        Write-Host "copied the completion extension into plugins/"
    } else {
        Write-Host "completion extension is not built yet, plugins/ stays empty"
    }

    $samples = Join-Path $root "samples"
    if (Test-Path $samples) {
        Get-ChildItem $samples | Copy-Item -Destination (Join-Path $DistDir "samples") -Recurse
    }

    Copy-Item (Join-Path $root "README.md") $DistDir
    Copy-Item (Join-Path $root "LICENSE") $DistDir
    Copy-Item (Join-Path $root "THIRD-PARTY-NOTICES.md") $DistDir

    Write-Host "dist ready: $DistDir"
} finally {
    Pop-Location
}
