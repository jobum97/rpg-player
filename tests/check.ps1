param([string]$Sdk = $env:ANDROID_HOME, [string]$Jdk = $env:JAVA_HOME)
$ErrorActionPreference = "Stop"
Set-Location "$PSScriptRoot\.."
if (!$Sdk) { $Sdk = "$HOME\AppData\Local\Android\Sdk" }
$android = (Get-ChildItem "$Sdk\platforms\android-*\android.jar" | Sort-Object FullName -Descending | Select-Object -First 1).FullName
New-Item -ItemType Directory -Force build\tests | Out-Null
$src = "app\src\main\java\dev\pocket\rpg"
& "$Jdk\bin\javac.exe" -encoding UTF-8 -cp "$android" -d build\tests "$src\Paths.java" "$src\Saves.java" "$src\GameTree.java" tests\PlayerTest.java
if ($LASTEXITCODE) { throw "Compilation failed" }
& "$Jdk\bin\java.exe" -cp "build\tests;$android" dev.pocket.rpg.PlayerTest
if ($LASTEXITCODE) { throw "Java checks failed" }
node --check app/src/main/assets/runtime.js
if ($LASTEXITCODE) { throw "JavaScript syntax check failed" }
node tests/runtime.cjs
if ($LASTEXITCODE) { throw "Runtime checks failed" }
