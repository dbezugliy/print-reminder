# Creates the key that signs your app. Run once, then back up the folder it prints:
# without this exact key, Android refuses to install updates over the existing app.
param([string]$Folder = "$env:USERPROFILE\.printreminder")
$ErrorActionPreference = 'Stop'

$store = Join-Path $Folder 'release.jks'
if (Test-Path $store) { Write-Host "A key already exists in $Folder. Nothing changed."; exit 0 }
# JAVA_HOME can point to a Java version that has since been replaced, so only accept a keytool that is really there.
$places = @()
if ($env:JAVA_HOME) { $places += Join-Path $env:JAVA_HOME 'bin\keytool.exe' }
$places += Get-Command keytool -CommandType Application -ErrorAction SilentlyContinue | ForEach-Object { $_.Source }
$places += "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe"
$places += Get-ChildItem "$env:ProgramFiles\Java\*\bin\keytool.exe" -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }
$keytool = $places | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $keytool) { throw 'No Java found. Install Android Studio or a JDK, then run this again.' }
New-Item -ItemType Directory -Force $Folder | Out-Null

$bytes = New-Object byte[] 24
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$env:PR_KEY_PASS = ($bytes | ForEach-Object { $_.ToString('x2') }) -join ''
$ErrorActionPreference = 'Continue'   # keytool reports progress on stderr
& $keytool -genkeypair -keystore $store -storetype PKCS12 -alias printreminder -keyalg RSA -keysize 4096 -validity 36500 -dname 'CN=Print Reminder' -storepass:env PR_KEY_PASS -keypass:env PR_KEY_PASS
$ErrorActionPreference = 'Stop'
if (-not (Test-Path $store)) { throw 'keytool could not create the key.' }

$ascii = [Text.Encoding]::ASCII
[IO.File]::WriteAllText((Join-Path $Folder 'signing.properties'), "KEYSTORE_FILE=$($store -replace '\\','/')`nKEYSTORE_PASSWORD=$env:PR_KEY_PASS`n", $ascii)
[IO.File]::WriteAllText((Join-Path $Folder 'KEYSTORE_PASSWORD.txt'), $env:PR_KEY_PASS, $ascii)
[IO.File]::WriteAllText((Join-Path $Folder 'KEYSTORE_BASE64.txt'), [Convert]::ToBase64String([IO.File]::ReadAllBytes($store)), $ascii)
Remove-Item Env:PR_KEY_PASS

Write-Host "Done. Back up this folder and keep it private: $Folder"
Write-Host 'On GitHub, add two repository secrets, each named after its .txt file with that file''s contents:'
Write-Host '  KEYSTORE_BASE64'
Write-Host '  KEYSTORE_PASSWORD'
