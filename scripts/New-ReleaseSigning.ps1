param(
    [string]$SigningDirectory = 'D:\p\signing\SimpleLedger',
    [string]$KeytoolPath = 'keytool'
)

$ErrorActionPreference = 'Stop'
$certificatePath = Join-Path $SigningDirectory 'simpleledger-release.keystore'
$credentialPath = Join-Path $SigningDirectory 'signing-credentials.clixml'
if ((Test-Path -LiteralPath $certificatePath) -or (Test-Path -LiteralPath $credentialPath)) {
    throw 'Signing material already exists. Refusing to overwrite it. Reuse the existing certificate for updates.'
}
New-Item -ItemType Directory -Path $SigningDirectory -Force | Out-Null
$randomBytes = New-Object byte[] 32
$randomGenerator = [Security.Cryptography.RandomNumberGenerator]::Create()
try { $randomGenerator.GetBytes($randomBytes) } finally { $randomGenerator.Dispose() }
$password = [Convert]::ToBase64String($randomBytes)
$securePassword = ConvertTo-SecureString -String $password -AsPlainText -Force
$credential = New-Object System.Management.Automation.PSCredential('simpleledger', $securePassword)
# On Windows, Export-Clixml encrypts the password with this user's DPAPI key.
$credential | Export-Clixml -LiteralPath $credentialPath
try {
    $env:SIMPLELEDGER_SIGNING_PASSWORD = $password
    & $KeytoolPath -genkeypair -noprompt -storetype PKCS12 -keystore $certificatePath `
        -alias simpleledger -keyalg RSA -keysize 3072 -validity 10000 `
        -dname 'CN=SimpleLedger,OU=Android,O=Personal' `
        -storepass:env SIMPLELEDGER_SIGNING_PASSWORD -keypass:env SIMPLELEDGER_SIGNING_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw 'keytool could not create the signing certificate.' }
    & $KeytoolPath -exportcert -rfc -keystore $certificatePath -alias simpleledger `
        -storepass:env SIMPLELEDGER_SIGNING_PASSWORD -file (Join-Path $SigningDirectory 'simpleledger-public.cer')
    if ($LASTEXITCODE -ne 0) { throw 'Could not export the public certificate.' }
    Write-Output "Signing certificate created at: $certificatePath"
    Write-Output 'Password is saved encrypted for the current Windows user; it was not printed.'
} finally {
    Remove-Item -LiteralPath 'Env:\SIMPLELEDGER_SIGNING_PASSWORD' -ErrorAction SilentlyContinue
    $password = $null
    $credential = $null
    $securePassword = $null
    [Array]::Clear($randomBytes, 0, $randomBytes.Length)
}
