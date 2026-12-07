<# B 侧发行组装：复用 A 侧打包器，补入可执行模拟上游、样例和许可说明。 #>
[CmdletBinding()]
param([string]$DistDir = "dist/b-side")
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    $distRoot = [System.IO.Path]::GetFullPath((Join-Path $root "dist"))
    $target = [System.IO.Path]::GetFullPath((Join-Path $root $DistDir))
    $prefix = $distRoot + [System.IO.Path]::DirectorySeparatorChar
    if (-not $target.StartsWith($prefix, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Output must be a child directory under the project's dist/ directory"
    }
    # A 侧脚本会重建目标目录；先验证其绝对路径，避免删除 dist 外的内容。
    & (Join-Path $PSScriptRoot "build-dist.ps1") -DistDir $target
    Copy-Item "mock-upstream-server/target/mock-upstream-server-0.1.0-all.jar" "$target/lib/"
    Copy-Item LICENSE,THIRD-PARTY-NOTICES.md,README.md -Destination $target
    Write-Host "B-side distribution ready: $target"
} finally {
    Pop-Location
}
