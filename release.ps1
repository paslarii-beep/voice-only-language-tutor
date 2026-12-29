# Builds the file people install: the release variant, signed with the permanent key.
# Result: out\VoiceTutor-<version>.apk and its SHA-256 checksum.
$env:JAVA_HOME = 'C:\Android\jdk17'
$env:ANDROID_HOME = 'C:\Android\sdk'
$env:ANDROID_SDK_ROOT = 'C:\Android\sdk'
$env:GRADLE_USER_HOME = 'C:\Android\gradle-home'
# Java cannot use a temporary folder with Cyrillic letters in its path.
$env:TEMP = 'C:\Android\tmp'
$env:TMP = 'C:\Android\tmp'
if (-not (Test-Path 'C:\Android\keys\keystore.properties')) { Write-Host 'No signing key: C:\Android\keys\keystore.properties'; exit 1 }
$env:VOICETUTOR_SIGNING = 'C:\Android\keys\keystore.properties'
$env:Path = "C:\Android\jdk17\bin;$env:Path"
Set-Location $PSScriptRoot
& .\gradlew.bat --no-daemon testDebugUnitTest assembleRelease
if ($LASTEXITCODE -ne 0) { Write-Host 'BUILD FAILED'; exit 1 }
$version = (Get-Content app\version.properties | Where-Object { $_ -match '^version=' }) -replace '^version=', ''
New-Item -ItemType Directory -Force out | Out-Null
$target = "out\VoiceTutor-$version.apk"
Copy-Item app\build\outputs\apk\release\app-release.apk $target -Force
$hash = (Get-FileHash $target -Algorithm SHA256).Hash.ToLower()
Write-Host "OK: $PSScriptRoot\$target"
Write-Host "SHA-256: $hash"
