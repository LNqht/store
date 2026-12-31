[CmdletBinding()]
param(
    [string]$SqlFile,
    [string]$VerifySqlFile,
    [string]$User = "root",
    [string]$DbHost = "127.0.0.1",
    [int]$Port = 3306,
    [string]$Password,
    [switch]$SkipVerify
)

# ============================================================================
# 用途：把 sql/init_full.sql 导入全新的 MySQL 实例（建立 8 个库 + 演示数据）
# 用法（在仓库根目录）：
#   . .\scripts\init-db.ps1
# 说明：
#   - 需要本机已安装 MySQL 8.0（脚本会自动在常见路径查找 mysql.exe）
#   - 密码通过交互输入，不会写入命令历史/脚本
#   - 不会自动删除旧库；如需清空重建，先自行执行 sql/reset_databases.sql
# ============================================================================

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
if (-not $SqlFile) {
    $SqlFile = Join-Path $repoRoot "sql\init_full.sql"
} elseif (-not [System.IO.Path]::IsPathRooted($SqlFile)) {
    $SqlFile = Join-Path $repoRoot $SqlFile
}
if (-not $VerifySqlFile) {
    $VerifySqlFile = Join-Path $repoRoot "sql\verify_seed.sql"
}
if (-not (Test-Path -LiteralPath $SqlFile)) {
    throw "找不到 SQL 文件：$SqlFile"
}

function Find-MySqlClient {
    $cmd = Get-Command mysql.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $candidates = @()
    foreach ($base in @("C:\Program Files\MySQL", "C:\Program Files (x86)\MySQL", "D:\MySQL", "D:\Program Files\MySQL")) {
        if (Test-Path -LiteralPath $base) {
            $candidates += Get-ChildItem -LiteralPath $base -Recurse -Filter "mysql.exe" -ErrorAction SilentlyContinue |
                Sort-Object FullName -Descending | Select-Object -ExpandProperty FullName
        }
    }
    if ($candidates.Count -gt 0) { return $candidates[0] }
    return $null
}

$mysql = Find-MySqlClient
if (-not $mysql) {
    throw "未找到 mysql.exe。请先安装 MySQL 8.0，或把 MySQL 的 bin 目录加入 PATH 后重试。"
}

if (-not $PSBoundParameters.ContainsKey("Password")) {
    $secure = Read-Host "请输入 MySQL 用户 [$User] 的密码（无密码直接回车）" -AsSecureString
    $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {
        $Password = [System.Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)
    } finally {
        [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}

$previousPwd = $env:MYSQL_PWD
$env:MYSQL_PWD = $Password
try {
    $mysqlArgs = @("-h", $DbHost, "-P", "$Port", "-u", $User, "--default-character-set=utf8mb4")
    Write-Host "正在导入 $SqlFile ..."
    $p = Start-Process -FilePath $mysql -ArgumentList $mysqlArgs -RedirectStandardInput $SqlFile -NoNewWindow -Wait -PassThru
    if ($p.ExitCode -ne 0) {
        throw "导入失败（mysql 退出码 $($p.ExitCode)）。请检查 MySQL 服务是否启动、账号密码是否正确、root 是否有建库权限。"
    }
    Write-Host "导入完成。"

    if (-not $SkipVerify -and (Test-Path -LiteralPath $VerifySqlFile)) {
        Write-Host "正在执行校验脚本 $VerifySqlFile ..."
        $v = Start-Process -FilePath $mysql -ArgumentList $mysqlArgs -RedirectStandardInput $VerifySqlFile -NoNewWindow -Wait -PassThru
        if ($v.ExitCode -ne 0) {
            Write-Warning "校验脚本执行失败（退出码 $($v.ExitCode)）。数据可能已导入，可稍后手动运行 sql/verify_seed.sql 查看。"
        }
    }

    Write-Host ""
    Write-Host "应用连接账号（init_full.sql 已创建）：store_app / Store@2027!Demo"
    Write-Host "本地演示账号："
    Write-Host "  后台管理员  admin123 / admin123"
    Write-Host "  消费者      alice / Alice@123456 、 bob / Bob@123456"
    Write-Host "请在 .env 中使用 MYSQL_USER=store_app、MYSQL_PASSWORD=Store@2027!Demo（或改成你自己的账号/强密码），然后启动服务。"
}
finally {
    if ($null -eq $previousPwd) {
        Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
    } else {
        $env:MYSQL_PWD = $previousPwd
    }
}
