param(
    [string]$EnvFile = (Join-Path $PSScriptRoot "..\.env")
)

# 用法（在仓库根目录）：
#   . .\scripts\load-env.ps1
# 作用：把 .env 中的 KEY=VALUE 注入当前 PowerShell 会话（不会写入系统环境变量）。

if (-not (Test-Path -LiteralPath $EnvFile)) {
    Write-Error "未找到环境变量文件：$EnvFile。请先复制 .env.example 为 .env 并填写。"
    exit 1
}

$count = 0
Get-Content -LiteralPath $EnvFile -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if ($line -eq "" -or $line.StartsWith("#")) { return }
    $idx = $line.IndexOf("=")
    if ($idx -lt 1) { return }
    $name = $line.Substring(0, $idx).Trim()
    $value = $line.Substring($idx + 1).Trim()
    if ($value.StartsWith('"') -and $value.EndsWith('"') -and $value.Length -ge 2) {
        $value = $value.Substring(1, $value.Length - 2)
    } elseif ($value.StartsWith("'") -and $value.EndsWith("'") -and $value.Length -ge 2) {
        $value = $value.Substring(1, $value.Length - 2)
    }
    Set-Item -Path ("Env:" + $name) -Value $value
    $count++
}

Write-Host "已加载 $count 个环境变量（当前 PowerShell 会话生效）。"
