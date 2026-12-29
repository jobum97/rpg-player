param([switch]$Offline)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $repo = 'jobum97/rpg-player'
    if ((git remote get-url --push origin) -ne "https://github.com/$repo.git" -or
        (git branch --show-current) -ne 'main') { throw 'Check origin and branch.' }
    if (git status --porcelain) { throw 'Commit the reviewed release files before publishing.' }
    $head = git rev-parse HEAD
    if ($LASTEXITCODE) { throw 'Missing release commit.' }
    $config = Get-Content app/build.gradle -Raw
    if ($config -notmatch "versionName\s+'(\d+\.\d+\.\d+)'") { throw 'Missing release version.' }
    $version = $Matches[1]
    $tag = "v$version"
    $name = "PocketRPG-$version.apk"
    $apk = "build/$name"
    $notes = "docs/releases/$tag.md"
    if (!(Test-Path -LiteralPath $notes)) { throw "Missing $notes" }
    git fetch origin main --tags
    if ($LASTEXITCODE) { throw 'Fetch failed.' }
    git merge-base --is-ancestor origin/main HEAD
    if ($LASTEXITCODE) { throw 'Update main first.' }
    $latest = gh api "repos/$repo/releases/latest" --jq .tag_name
    if ($LASTEXITCODE -or $latest -notmatch '^v\d+\.\d+\.\d+$') { throw 'Cannot check latest version.' }
    if ([version]$version -le [version]$latest.Substring(1)) { throw "Already published at $latest or later." }
    $existing = git tag --list $tag
    if ($existing -and (git rev-list -1 $tag) -ne $head) { throw 'Tag points to another commit.' }
    & .\release.ps1 -Offline:$Offline
    $sdk = $env:ANDROID_HOME
    if (Test-Path '.local/sdk/platforms/android-35/android.jar') { $sdk = "$PWD\.local\sdk" }
    & .\tests\check.ps1 -Sdk $sdk
    if ((git rev-parse HEAD) -ne $head -or (git status --porcelain)) { throw 'Source changed during build.' }
    $digest = (Get-FileHash $apk).Hash.ToLowerInvariant()
    if ((Get-Content "$apk.sha256" -Raw).Trim() -ne "$digest  $name") { throw 'Checksum mismatch.' }
    if (!$existing) {
        git tag -a $tag -m "Pocket RPG $version for Android" $head
        if ($LASTEXITCODE) { throw 'Tag creation failed.' }
    }
    git push --atomic origin main "refs/tags/$tag"
    if ($LASTEXITCODE) { throw 'Push failed.' }
    gh release create $tag $apk "$apk.sha256" --repo $repo --verify-tag --latest --title "Pocket RPG $version · Android" --notes-file $notes
    if ($LASTEXITCODE) { throw 'Release creation failed. Inspect GitHub before retrying.' }
    $verify = New-Item -ItemType Directory -Path ".local/release-verify/$([Guid]::NewGuid().ToString('N'))" -Force
    gh release download $tag --repo $repo --dir $verify.FullName --pattern "$name*"
    if ($LASTEXITCODE) { throw 'Release download failed.' }
    foreach ($file in @($name,"$name.sha256")) {
        if ((Get-FileHash "build/$file").Hash -ne (Get-FileHash (Join-Path $verify.FullName $file)).Hash) {
            throw "Published file differs: $file"
        }
    }
    if ((gh api "repos/$repo/releases/latest" --jq .tag_name) -ne $tag) { throw 'Check the latest release.' }
    Write-Output "Verified https://github.com/$repo/releases/tag/$tag"
} finally { Pop-Location }
