param([switch]$Offline, [switch]$InitializeSigning)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    if (!$env:JAVA_HOME) { throw 'Set JAVA_HOME to JDK 17 or 21.' }
    if (Test-Path '.local\sdk\platforms\android-35\android.jar') {
        $env:ANDROID_HOME = "$PWD\.local\sdk"
        $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
    }
    if (!$env:ANDROID_HOME) { $env:ANDROID_HOME = "$HOME\AppData\Local\Android\Sdk" }
    $env:GRADLE_USER_HOME = "$PWD\.local\gradle"
    $env:ANDROID_USER_HOME = "$PWD\.local\.android"
    $dir = "$PWD\.local\signing"
    $key = "$dir\pocket-rpg.p12"
    $password = "$dir\password.dpapi"
    if ($InitializeSigning) {
        if ((Test-Path $key) -or (Test-Path $password)) { throw 'Signing material already exists.' }
        New-Item -ItemType Directory -Force $dir | Out-Null
        $bytes = New-Object byte[] 32
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $secret = ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
        [Array]::Clear($bytes,0,$bytes.Length)
        $secret | ConvertFrom-SecureString | Set-Content $password -Encoding ASCII
        try {
            $env:POCKET_RELEASE_PASS = [Net.NetworkCredential]::new('', $secret).Password
            & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -storetype PKCS12 -keystore $key -alias pocket-rpg -keyalg RSA -keysize 3072 -validity 10950 -dname 'CN=Pocket RPG' -storepass:env POCKET_RELEASE_PASS -keypass:env POCKET_RELEASE_PASS
            if ($LASTEXITCODE) { throw 'Signing key generation failed.' }
        } finally { Remove-Item Env:POCKET_RELEASE_PASS -ErrorAction SilentlyContinue }
    }
    if (!(Test-Path $key) -or !(Test-Path $password)) { throw 'Missing existing signing key or password. Restore the signing backup.' }
    $options = @('--no-daemon','--max-workers=3')
    if ($Offline) { $options += '--offline' }
    & .\gradlew.bat @options :app:assembleRelease :app:lintRelease :app:testReleaseUnitTest
    if ($LASTEXITCODE) { throw 'Release build or tests failed.' }
    $bt = Get-ChildItem "$env:ANDROID_HOME\build-tools" -Directory |
        Where-Object Name -Match '^\d+\.\d+\.\d+$' |
        Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
    $out = "$PWD\app\build\outputs\apk\release"
    $metadata = (Get-Content "$out\output-metadata.json" -Raw | ConvertFrom-Json).elements[0]
    $apk = "$out\$($metadata.outputFile)"
    $name = "PocketRPG-$($metadata.versionName).apk"
    New-Item -ItemType Directory -Force build | Out-Null
    $dest = "$PWD\build\$name"
    $signer = "$($bt.FullName)\lib\apksigner.jar"
    $java = "$env:JAVA_HOME\bin\java.exe"
    try {
        $secret = Get-Content $password | ConvertTo-SecureString
        $env:POCKET_RELEASE_PASS = [Net.NetworkCredential]::new('', $secret).Password
        & $java -jar $signer sign --ks $key --ks-key-alias pocket-rpg --ks-pass env:POCKET_RELEASE_PASS --out $dest $apk
        if ($LASTEXITCODE) { throw 'Signing failed.' }
    } finally { Remove-Item Env:POCKET_RELEASE_PASS -ErrorAction SilentlyContinue }
    & $java -jar $signer verify --verbose --print-certs $dest
    if ($LASTEXITCODE) { throw 'Signature verification failed.' }
    & "$($bt.FullName)\zipalign.exe" -c 4 $dest
    if ($LASTEXITCODE) { throw 'APK not aligned.' }
    $hash = (Get-FileHash $dest -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $name" | Set-Content "$dest.sha256" -Encoding ASCII
    Write-Output "$hash  $name"
} finally {
    Pop-Location
}
