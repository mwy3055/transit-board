# Sign an unsigned release locally. The Android signing password never goes through Gradle.
[CmdletBinding()]
param(
    [string] $UnsignedApk = 'app/build/outputs/apk/release/app-release-unsigned.apk',
    [string] $OutputDirectory = 'app/build/outputs/hsk/release',
    [string] $BuildTools = 'D:/AndroidSDK/build-tools/37.0.0'
)
$ErrorActionPreference = 'Stop'
$expectedCertificate = 'ad9fc9083c5c2da870f947a318571187ae9e6b6b72265d156c5135ef3ae1630e'
$signingDirectory = Join-Path $HOME '.android/transitboard-release'
$keystore = Join-Path $signingDirectory 'transitboard.p12'
$protectedPassword = Join-Path $signingDirectory 'password.dpapi'
$inputFile = (Resolve-Path -LiteralPath $UnsignedApk).Path
$apksigner = Join-Path $BuildTools 'apksigner.bat'
$manifest = @(& (Join-Path $BuildTools 'aapt.exe') dump badging $inputFile)
if ($LASTEXITCODE -ne 0 -or $manifest.Count -eq 0 -or
    $manifest[0] -notmatch "^package: name='com\.hsk\.transitboard' versionCode='([1-9][0-9]*)'") {
    throw 'Expected the Transit Board production application ID and a positive version code.'
}
$code = $Matches[1]
if ($manifest -match '^application-debuggable' -or !($manifest -match "^sdkVersion:'23'$")) {
    throw 'Expected the regular non-debuggable release build.'
}
$xml = & (Join-Path $BuildTools 'aapt.exe') dump xmltree $inputFile AndroidManifest.xml
if ($LASTEXITCODE -ne 0 -or ($xml -match 'LocalReadback|SeoulKeyProvider|localtransition') -or
    !($xml -match 'io.github.hsk.updater.compose.InstallReceiver')) {
    throw 'Unexpected components in the release manifest.'
}
if (!(Test-Path -LiteralPath $OutputDirectory)) {
    New-Item -ItemType Directory -Path $OutputDirectory | Out-Null
}
$output = Join-Path (Resolve-Path -LiteralPath $OutputDirectory).Path "com.hsk.transitboard-$code.apk"
if ((Test-Path -LiteralPath $output) -or (Test-Path -LiteralPath "$output.idsig")) {
    throw 'An artifact already exists. Choose a fresh directory or increase versionCode.'
}
$previousPassword = $env:TRANSITBOARD_SIGNING_PASSWORD
$previousJavaHome = $env:JAVA_HOME
try {
    $env:JAVA_HOME = (Get-ChildItem -Directory -Path "$HOME/.vscode/extensions/redhat.java-*/jre/21.*-win32-x86_64" |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
    Add-Type -AssemblyName System.Security
    $bytes = [System.Security.Cryptography.ProtectedData]::Unprotect(
        [IO.File]::ReadAllBytes($protectedPassword), $null, [Security.Cryptography.DataProtectionScope]::CurrentUser)
    try { $env:TRANSITBOARD_SIGNING_PASSWORD = [Text.Encoding]::UTF8.GetString($bytes) }
    finally { [Array]::Clear($bytes, 0, $bytes.Length) }
    & $apksigner sign --ks $keystore --ks-type PKCS12 --ks-key-alias transitboard `
        --ks-pass env:TRANSITBOARD_SIGNING_PASSWORD --key-pass env:TRANSITBOARD_SIGNING_PASSWORD `
        --debuggable-apk-permitted false --v4-signing-enabled false --out $output $inputFile
    if ($LASTEXITCODE -ne 0) { throw 'Release signing failed.' }
    $env:TRANSITBOARD_SIGNING_PASSWORD = $null
    $verified = & $apksigner verify --verbose --print-certs $output
    $fingerprints = @($verified | Where-Object { $_ -match 'certificate SHA-256 digest:' })
    if ($LASTEXITCODE -ne 0 -or !$fingerprints.Count -or ($fingerprints -notmatch "$expectedCertificate$")) {
        throw 'The signature does not match the Transit Board release certificate.'
    }
    Get-FileHash -LiteralPath $output -Algorithm SHA256
} finally {
    $env:TRANSITBOARD_SIGNING_PASSWORD = $previousPassword
    $env:JAVA_HOME = $previousJavaHome
}
