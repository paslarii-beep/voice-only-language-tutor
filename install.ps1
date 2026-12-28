# Installs out\EnglishTutor.apk on the phone connected by USB (USB debugging must be on).
# Lessons, mistakes, words and the key on the phone are kept.
$adb = 'C:\Android\platform-tools\adb.exe'
& $adb devices
& $adb install -r "$PSScriptRoot\out\EnglishTutor.apk"
