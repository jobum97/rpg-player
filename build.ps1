param([switch]$Offline)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    if (Test-Path '.local\sdk\platforms\android-35\android.jar') {
        $env:ANDROID_HOME = "$PWD\.local\sdk"
        $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
    }
    if (!$env:ANDROID_HOME) { $env:ANDROID_HOME = "$HOME\AppData\Local\Android\Sdk" }
    if (!$env:JAVA_HOME) { throw 'Set JAVA_HOME to JDK 17 or 21.' }
    $env:GRADLE_USER_HOME = "$PWD\.local\gradle"
    $env:ANDROID_USER_HOME = "$PWD\.local\.android"
    $options = @('--no-daemon','--max-workers=3')
    if ($Offline) { $options += '--offline' }
    & .\gradlew.bat @options :app:assembleDebug :app:lintDebug :app:testDebugUnitTest
    if ($LASTEXITCODE) { throw 'Gradle build or tests failed.' }
    $bt = Get-ChildItem "$env:ANDROID_HOME\build-tools" -Directory |
        Where-Object Name -Match '^\d+\.\d+\.\d+$' |
        Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
    $source = 'app\build\outputs\apk\debug\app-debug.apk'
    & "$env:JAVA_HOME\bin\java.exe" -jar "$($bt.FullName)\lib\apksigner.jar" verify --verbose $source
    if ($LASTEXITCODE) { throw 'APK signature check failed.' }
    New-Item -ItemType Directory -Force build | Out-Null
    Copy-Item -LiteralPath $source -Destination build\PocketRPG-debug.apk
    Get-FileHash -Algorithm SHA256 build\PocketRPG-debug.apk
} finally {
    Pop-Location
}
