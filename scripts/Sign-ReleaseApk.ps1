param(
    [Parameter(Mandatory = $true)][string]$InputApk,
    [Parameter(Mandatory = $true)][string]$BuildToolsDirectory,
    [string]$SigningDirectory = 'D:\p\signing\SimpleLedger',
    [string]$OutputApk = 'D:\p\releases\SimpleLedger\SimpleLedger.apk',
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
if ((Test-Path -LiteralPath $OutputApk) -and -not $Force) { throw 'Output APK already exists. Use -Force only if you intend to replace it.' }
$credential = Import-Clixml -LiteralPath (Join-Path $SigningDirectory 'signing-credentials.clixml')
$certificate = Join-Path $SigningDirectory 'simpleledger-release.keystore'
$zipalign = Join-Path $BuildToolsDirectory 'zipalign.exe'
$apksigner = Join-Path $BuildToolsDirectory 'apksigner.bat'
$aligned = [IO.Path]::GetTempFileName()
try {
    New-Item -ItemType Directory -Path (Split-Path -Parent $OutputApk) -Force | Out-Null
    & $zipalign -P 16 -f 4 $InputApk $aligned
    if ($LASTEXITCODE -ne 0) { throw 'APK alignment failed.' }
    $env:SIMPLELEDGER_RELEASE_PASSWORD = $credential.GetNetworkCredential().Password
    & $apksigner sign --ks $certificate --ks-key-alias $credential.UserName `
        --ks-pass env:SIMPLELEDGER_RELEASE_PASSWORD --key-pass env:SIMPLELEDGER_RELEASE_PASSWORD `
        --out $OutputApk $aligned
    if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }
    & $apksigner verify --verbose --print-certs $OutputApk
    if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
    & $zipalign -c -P 16 4 $OutputApk
    if ($LASTEXITCODE -ne 0) { throw 'Signed APK alignment verification failed.' }
    $hash = (Get-FileHash -LiteralPath $OutputApk -Algorithm SHA256).Hash.ToLowerInvariant()
    [IO.File]::WriteAllText("$OutputApk.sha256", "$hash  $([IO.Path]::GetFileName($OutputApk))`n", (New-Object Text.UTF8Encoding($false)))
    Write-Output "Verified release APK: $OutputApk"
} finally {
    Remove-Item -LiteralPath 'Env:\SIMPLELEDGER_RELEASE_PASSWORD' -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $aligned -ErrorAction SilentlyContinue
    $credential = $null
}
