param(
    [Parameter(Mandatory = $true)]
    [string]$KeystorePath
)

$ErrorActionPreference = 'Stop'
$certificateFile = Get-Item -LiteralPath $KeystorePath
if ($certificateFile.PSIsContainer) { throw '请选择签名证书文件，不要选择文件夹。' }
$encodedCertificate = [Convert]::ToBase64String([IO.File]::ReadAllBytes($certificateFile.FullName))
Set-Clipboard -Value $encodedCertificate
$encodedCertificate = $null
Write-Host '证书文件的 Base64 已复制到剪贴板。'
Write-Host '请粘贴到 GitHub Secret：ANDROID_KEYSTORE_BASE64。请勿粘贴到聊天或源码。'
Write-Host '另外分别设置：ANDROID_KEYSTORE_PASSWORD、ANDROID_KEY_ALIAS、ANDROID_KEY_PASSWORD。'
Write-Host '完成后可以复制其他普通文字，以清除剪贴板中的证书。'
