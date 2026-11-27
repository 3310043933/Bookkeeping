param(
    [string]$SigningDirectory = 'D:\p\signing\SimpleLedger',
    [string]$Repository = '3310043933/Bookkeeping',
    [ValidateSet('Clipboard', 'Upload')]
    [string]$Mode = 'Clipboard'
)

$ErrorActionPreference = 'Stop'
$credential = Import-Clixml -LiteralPath (Join-Path $SigningDirectory 'signing-credentials.clixml')
if ($credential -isnot [System.Management.Automation.PSCredential]) { throw 'Invalid local signing credentials.' }
$certificate = Join-Path $SigningDirectory 'simpleledger-release.keystore'
$password = $credential.GetNetworkCredential().Password
$values = [ordered]@{
    ANDROID_KEYSTORE_BASE64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($certificate))
    ANDROID_KEYSTORE_PASSWORD = $password
    ANDROID_KEY_ALIAS = $credential.UserName
    ANDROID_KEY_PASSWORD = $password
}
try {
    if ($Mode -eq 'Upload') {
        if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw 'GitHub CLI is not installed. Run this script in Clipboard mode instead.' }
        & gh auth status
        if ($LASTEXITCODE -ne 0) { throw 'Sign in with gh auth login first, or use Clipboard mode.' }
        foreach ($name in $values.Keys) {
            $values[$name] | & gh secret set $name --repo $Repository
            if ($LASTEXITCODE -ne 0) { throw "Upload failed for $name. No password values were printed." }
            Write-Host "Uploaded: $name"
        }
        Write-Host 'All four repository secrets have been configured.'
    } else {
        Write-Host "Open: https://github.com/$Repository/settings/secrets/actions"
        Write-Host 'For each step: click New repository secret, enter the NAME, paste the clipboard into SECRET, and save.'
        Write-Host 'The script never prints secret values. Do not paste them into chat.'
        foreach ($name in $values.Keys) {
            $null = Read-Host "Press Enter when ready to configure $name"
            Set-Clipboard -Value $values[$name]
            Write-Host "NAME: $name"
            Write-Host 'SECRET: paste the clipboard, then click Add secret.'
            $null = Read-Host 'Press Enter only after saving this secret'
        }
        Set-Clipboard -Value ''
        Write-Host 'Finished. Clipboard cleared. Now push your code to trigger the APK release.'
    }
} finally {
    foreach ($name in @($values.Keys)) { $values[$name] = $null }
    $password = $null
    $credential = $null
}
