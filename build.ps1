# Builds the app and runs its tests. Result: out\EnglishTutor.apk
# Java 17 and the Android SDK live in C:\Android (installed 28.12.2026).
$env:JAVA_HOME = 'C:\Android\jdk17'
$env:ANDROID_HOME = 'C:\Android\sdk'
$env:ANDROID_SDK_ROOT = 'C:\Android\sdk'
$env:GRADLE_USER_HOME = 'C:\Android\gradle-home'
# Java cannot use a temporary folder with Cyrillic letters in its path.
$env:TEMP = 'C:\Android\tmp'
$env:TMP = 'C:\Android\tmp'
$env:Path = "C:\Android\jdk17\bin;$env:Path"
Set-Location $PSScriptRoot
& .\gradlew.bat --no-daemon testDebugUnitTest assembleDebug
if ($LASTEXITCODE -ne 0) { Write-Host 'BUILD FAILED'; exit 1 }
New-Item -ItemType Directory -Force out | Out-Null
Copy-Item app\build\outputs\apk\debug\app-debug.apk out\EnglishTutor.apk -Force
Write-Host "OK: $PSScriptRoot\out\EnglishTutor.apk"
