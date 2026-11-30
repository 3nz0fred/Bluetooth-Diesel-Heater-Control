# Release build: tests, signed + shrunk APK, copied to dist\BluetoothDieselHeaterControl-<versionName>.apk, size checked (<= 10 MB).
#   .\build.ps1 [-SkipTests]
# The release key (%USERPROFILE%\.android-keys\sunster-heater.jks) and keystore.properties are created on the first run
# if both are absent; an existing key or properties file is never touched or overwritten.
param([switch]$SkipTests)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
. (Join-Path $PSScriptRoot 'env.ps1')

$maxBytes = 10MB
$jks = Join-Path $env:USERPROFILE '.android-keys\sunster-heater.jks'
$props = Join-Path $PSScriptRoot 'keystore.properties'

# versionName comes from app\build.gradle.kts (the one place it is set)
$gradleText = Get-Content (Join-Path $PSScriptRoot 'app\build.gradle.kts') -Raw
if ($gradleText -notmatch 'versionName\s*=\s*"([^"]+)"') { throw 'versionName not found in app\build.gradle.kts' }
$version = $Matches[1]

# ---- release key, created once ------------------------------------------------------------------------------------
if ((Test-Path $jks) -and (Test-Path $props)) {
    # nothing to do: leave both exactly as they are
} elseif ((Test-Path $jks) -xor (Test-Path $props)) {
    throw "Only one of the key ($jks) and keystore.properties exists. Refusing to create or overwrite either: restore the missing one."
} else {
    New-Item -ItemType Directory -Force (Split-Path $jks) | Out-Null
    function New-Password {
        $b = New-Object byte[] 24
        [System.Security.Cryptography.RandomNumberGenerator]::Fill($b)
        ([Convert]::ToBase64String($b)) -replace '[^A-Za-z0-9]', 'x'
    }
    $pw = New-Password      # a PKCS12 store has one password, used for the key too
    & keytool -genkeypair -keystore $jks -alias sunster-heater -keyalg RSA -keysize 4096 -validity 10000 `
        -dname 'CN=Bluetooth Diesel Heater Control' -storepass $pw -keypass $pw *> $null
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $jks)) { throw 'keytool failed to create the release key' }
    $path = $jks -replace '\\', '/'
    "storeFile=$path`nstorePassword=$pw`nkeyAlias=sunster-heater`nkeyPassword=$pw" | Set-Content $props -Encoding ascii
    Write-Host "Created the release key and keystore.properties (passwords not shown). Back the .jks up: losing it means no updates over an installed app."
}

# the key named by keystore.properties must exist
$storeLine = Get-Content $props | Where-Object { $_ -like 'storeFile=*' } | Select-Object -First 1
if (-not $storeLine) { throw 'keystore.properties has no storeFile=' }
$storeFile = $storeLine.Substring('storeFile='.Length)
if (-not (Test-Path $storeFile)) { throw "the key file named in keystore.properties does not exist: $storeFile" }

# ---- build --------------------------------------------------------------------------------------------------------
if (-not $SkipTests) {
    & .\gradlew.bat :core:test :app:testDebugUnitTest
    if ($LASTEXITCODE -ne 0) { throw 'unit tests failed' }
}

& .\gradlew.bat :app:assembleRelease
if ($LASTEXITCODE -ne 0) { throw 'assembleRelease failed' }

$src = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'
if (-not (Test-Path $src)) { throw "release APK not found: $src" }

$size = (Get-Item $src).Length
if ($size -gt $maxBytes) {
    throw ('APK is {0:N2} MB, over the 10 MB limit; nothing was copied to dist' -f ($size / 1MB))
}

$dist = Join-Path $PSScriptRoot 'dist'
New-Item -ItemType Directory -Force $dist | Out-Null
$dest = Join-Path $dist "BluetoothDieselHeaterControl-$version.apk"
Copy-Item $src $dest -Force
'{0}  {1:N0} bytes ({2:N2} MB)' -f $dest, $size, ($size / 1MB)
