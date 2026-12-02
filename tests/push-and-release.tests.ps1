param([string]$ProjectDirectory = (Split-Path -Parent $PSScriptRoot))
$ErrorActionPreference = 'Stop'
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('ledger-push-test-'+[guid]::NewGuid().ToString('N'))
$remote = Join-Path $fixture 'remote.git'
$checkout = Join-Path $fixture 'source'
$other = Join-Path $fixture 'other'
$utf8 = New-Object Text.UTF8Encoding($false)
function Test-Git([string]$Directory,[string[]]$Arguments) {
    $ErrorActionPreference = 'Continue'
    $output = @(& git -C $Directory @Arguments 2>&1)
    $code = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($code -ne 0) { throw ($output -join "`n") }
    return @($output | ForEach-Object { $_.ToString() })
}
function Assert-True([bool]$Condition,[string]$Message) { if (-not $Condition) { throw $Message } }
function Run-Pusher([int]$ExpectedExit) {
    $ErrorActionPreference = 'Continue'
    $output = @(& $shellExe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $checkout 'scripts/push-and-release.ps1') -NoBrowser -Message 'Synthetic update' 2>&1)
    $code = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($code -ne $ExpectedExit) { throw ("Unexpected exit $code`n"+($output -join "`n")) }
}
New-Item -ItemType Directory -Path $fixture -Force | Out-Null
$shellExe = if ($env:OS -eq 'Windows_NT') { Join-Path $env:SystemRoot 'System32/WindowsPowerShell/v1.0/powershell.exe' } else { (Get-Command pwsh).Source }
Test-Git $fixture @('init','--bare','--initial-branch=master',$remote) | Out-Null
Test-Git $fixture @('clone',$remote,$checkout) | Out-Null
Test-Git $checkout @('checkout','-b','master') | Out-Null
Test-Git $checkout @('config','user.name','Local release test') | Out-Null
Test-Git $checkout @('config','user.email','local-test@example.invalid') | Out-Null
Test-Git $checkout @('config','commit.gpgsign','false') | Out-Null
foreach ($dir in @('scripts','.github/workflows')) { New-Item -ItemType Directory -Path (Join-Path $checkout $dir) -Force | Out-Null }
Copy-Item -LiteralPath (Join-Path $ProjectDirectory 'scripts/push-and-release.ps1') -Destination (Join-Path $checkout 'scripts/push-and-release.ps1')
[IO.File]::WriteAllText((Join-Path $checkout '.github/workflows/android-release.yml'),"name: Synthetic workflow`non:`n  push:`n    branches: [master, main]`n",$utf8)
[IO.File]::WriteAllText((Join-Path $checkout 'README.md'),'Initial fixture',$utf8)
Test-Git $checkout @('add','--all') | Out-Null
Test-Git $checkout @('commit','-m','Initial fixture') | Out-Null
Test-Git $checkout @('push','origin','master') | Out-Null

[IO.File]::WriteAllText((Join-Path $checkout 'README.md'),'Changed source',$utf8)
[IO.File]::WriteAllText((Join-Path $checkout 'Example.kt'),'// New source',$utf8)
Run-Pusher 0
$head = (Test-Git $checkout @('rev-parse','HEAD')) -join ''
Assert-True (((Test-Git $remote @('rev-parse','refs/heads/master')) -join '') -eq $head) 'Remote branch does not match committed source.'
Assert-True (((Test-Git $remote @('show','master:Example.kt')) -join '') -eq '// New source') 'Untracked source was not committed and pushed.'
Assert-True (@(Test-Git $checkout @('status','--porcelain')).Count -eq 0) 'Checkout is not clean.'
Run-Pusher 0
Assert-True (((Test-Git $checkout @('rev-parse','HEAD')) -join '') -eq $head) 'No-op push created an unnecessary commit.'

[IO.File]::WriteAllText((Join-Path $checkout 'private-secret.json'),'synthetic-secret',$utf8)
Run-Pusher 1
Assert-True (((Test-Git $checkout @('rev-parse','HEAD')) -join '') -eq $head) 'Sensitive file rejection created a commit.'
Remove-Item -LiteralPath (Join-Path $checkout 'private-secret.json')

Test-Git $checkout @('checkout','-b','feature/test') | Out-Null
Run-Pusher 1
Test-Git $checkout @('checkout','master') | Out-Null

Test-Git $checkout @('checkout','-b','main') | Out-Null
Run-Pusher 0
Assert-True (((Test-Git $remote @('rev-parse','refs/heads/main')) -join '') -eq $head) 'Main branch was not pushed correctly.'
Test-Git $checkout @('checkout','master') | Out-Null

$commitHook = Join-Path $checkout '.git/hooks/pre-commit'
[IO.File]::WriteAllText($commitHook,"#!/bin/sh`nexit 1`n",$utf8)
if ($env:OS -ne 'Windows_NT') { & chmod +x $commitHook }
[IO.File]::WriteAllText((Join-Path $checkout 'README.md'),'Must not push failed commit',$utf8)
Run-Pusher 1
Assert-True (((Test-Git $remote @('rev-parse','refs/heads/master')) -join '') -eq $head) 'Commit failure changed remote branch.'
Remove-Item -LiteralPath $commitHook
Run-Pusher 0
$head = (Test-Git $checkout @('rev-parse','HEAD')) -join ''

# Simulate a server rejecting the actual update, while allowing --dry-run.
$receiveHook = Join-Path $remote 'hooks/pre-receive'
[IO.File]::WriteAllText($receiveHook,"#!/bin/sh`nexit 1`n",$utf8)
if ($env:OS -ne 'Windows_NT') { & chmod +x $receiveHook }
[IO.File]::WriteAllText((Join-Path $checkout 'Retry.kt'),'// Retry source',$utf8)
Run-Pusher 1
$retained = (Test-Git $checkout @('rev-parse','HEAD')) -join ''
Assert-True ($retained -ne $head) 'Rejected push did not retain the local commit.'
Assert-True (((Test-Git $remote @('rev-parse','refs/heads/master')) -join '') -eq $head) 'Rejected push updated remote.'
Remove-Item -LiteralPath $receiveHook
Run-Pusher 0
Assert-True (((Test-Git $remote @('rev-parse','refs/heads/master')) -join '') -eq $retained) 'Retry did not push the retained commit.'
Assert-True (((Test-Git $checkout @('rev-parse','HEAD')) -join '') -eq $retained) 'Retry created an extra commit.'

Test-Git $fixture @('clone',$remote,$other) | Out-Null
Test-Git $other @('config','user.name','Other fixture') | Out-Null
Test-Git $other @('config','user.email','other@example.invalid') | Out-Null
Test-Git $other @('config','commit.gpgsign','false') | Out-Null
[IO.File]::WriteAllText((Join-Path $other 'Remote.kt'),'// Remote source',$utf8)
Test-Git $other @('add','--all') | Out-Null
Test-Git $other @('commit','-m','Remote update') | Out-Null
Test-Git $other @('push','origin','master') | Out-Null
[IO.File]::WriteAllText((Join-Path $checkout 'Local.kt'),'// Pending local source',$utf8)
Run-Pusher 1
Assert-True (((Test-Git $checkout @('rev-parse','HEAD')) -join '') -eq $retained) 'Remote divergence created a new local commit.'
Assert-True (Test-Path -LiteralPath (Join-Path $checkout 'Local.kt')) 'Pending local source was lost.'
Write-Output 'Local-only integration checks passed: commit and push, source inclusion, no-op, sensitive files, branch checks, commit failure, rejected push with retained commit, retry, and remote divergence.'
