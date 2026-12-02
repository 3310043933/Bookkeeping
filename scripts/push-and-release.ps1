param(
    [string]$Message,
    [switch]$NoBrowser
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot

function Invoke-LedgerGit {
    param([string[]]$Arguments, [switch]$Capture)
    $ErrorActionPreference = 'Continue'
    $output = @(& git -c core.quotepath=false -C $repo @Arguments 2>&1)
    $code = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($code -ne 0) { throw (('git '+($Arguments -join ' ')+' failed: ')+($output -join "`n")) }
    if ($Capture) { return @($output | ForEach-Object { $_.ToString() }) }
    foreach ($line in $output) { Write-Host $line }
}

try {
    if (-not (Get-Command git -ErrorAction SilentlyContinue)) { throw '请先安装 Git for Windows。' }
    $branch = (Invoke-LedgerGit -Arguments @('symbolic-ref','--quiet','--short','HEAD') -Capture) -join ''
    if ($branch -notin @('master','main')) { throw '请切换到 master 或 main 分支；这两个分支推送后才会自动发布。' }
    $remote = (Invoke-LedgerGit -Arguments @('remote','get-url','origin') -Capture) -join ''
    if (-not $remote) { throw '请先配置 origin 远程仓库。' }
    if (-not (Test-Path -LiteralPath (Join-Path $repo '.github/workflows/android-release.yml'))) { throw '未找到自动发布工作流，已停止推送。' }
    if (@(Invoke-LedgerGit -Arguments @('diff','--name-only','--diff-filter=U') -Capture).Count) { throw '存在未解决的合并冲突，请处理后重试。' }

    # Include tracked paths as well, so a previously staged key cannot slip through.
    $candidates = @(Invoke-LedgerGit -Arguments @('ls-files','--cached','--others','--exclude-standard') -Capture)
    foreach ($path in $candidates) {
        if ($path -match '(?i)\.(jks|keystore|p12|pfx|apk|aab|clixml)$|(^|/)(\.env(\..*)?|local\.properties|.*signing.*\.properties|.*(secret|credential).*\.(txt|json|ya?ml))$|(^|/)(build|\.gradle|\.secrets)/') {
            throw ('发现私密文件或构建产物，已停止提交：'+$path)
        }
    }
    Write-Host ('项目：'+$repo)
    Write-Host ('推送分支：'+$branch)
    Write-Host '正在检查远程连接和推送权限…'
    $remoteRef = @(Invoke-LedgerGit -Arguments @('ls-remote','--heads','origin',('refs/heads/'+$branch)) -Capture)
    $remoteHead = if ($remoteRef.Count) { ($remoteRef[0] -split '\s+')[0] } else { '' }
    Invoke-LedgerGit -Arguments @('push','--dry-run','origin',('HEAD:refs/heads/'+$branch))

    $changes = @(Invoke-LedgerGit -Arguments @('status','--porcelain','--untracked-files=normal') -Capture)
    if ($changes.Count) {
        if ([string]::IsNullOrWhiteSpace($Message)) { $Message = 'Update SimpleLedger '+(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') }
        Invoke-LedgerGit -Arguments @('add','--all')
        Invoke-LedgerGit -Arguments @('diff','--cached','--check')
        Invoke-LedgerGit -Arguments @('commit','-m',$Message)
    } else { Write-Host '没有未提交修改，将推送已有的本地提交。' }

    $head = (Invoke-LedgerGit -Arguments @('rev-parse','HEAD') -Capture) -join ''
    if ($head -eq $remoteHead) {
        Write-Host '源码已与远程一致，无需推送；本次不会产生重复 Release。'
        exit 0
    }
    try {
        Invoke-LedgerGit -Arguments @('push','--set-upstream','origin',('HEAD:refs/heads/'+$branch))
    } catch {
        Write-Host '推送失败，本地提交已保留。修复网络或权限问题后，再次双击本脚本即可重试。'
        throw
    }
    Write-Host '源码已推送。GitHub 将自动测试、编译、签名并发布新的 Release。'
    Write-Host '推送成功不代表打包完成，请在 Actions 查看结果；四项 ANDROID_* 签名 Secrets 需要已配置。'
    $slug = [regex]::Match($remote,'github\.com[:/]([^/]+/[^/]+?)(?:\.git)?/?$')
    if ($slug.Success) {
        $url = 'https://github.com/'+$slug.Groups[1].Value
        Write-Host ($url+'/actions')
        Write-Host ($url+'/releases/latest')
        Write-Host ($url+'/releases/latest/download/SimpleLedger.apk')
        if (-not $NoBrowser -and $env:OS -eq 'Windows_NT') {
            try { Start-Process ($url+'/actions') | Out-Null } catch { Write-Host '请手动打开上方 Actions 链接。' }
        }
    }
    exit 0
} catch {
    Write-Host ('自动提交推送未完成：'+$_.Exception.Message) -ForegroundColor Red
    Write-Host '未强制覆盖远程历史，也未删除本地提交。'
    exit 1
}
