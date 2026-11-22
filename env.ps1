$jdk = Join-Path $env:LOCALAPPDATA 'Programs\Temurin\jdk-17'
$sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$env:JAVA_HOME = $jdk
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$new = @(
  (Join-Path $jdk 'bin'),
  (Join-Path $sdk 'platform-tools'),
  (Join-Path $sdk 'cmdline-tools\latest\bin'),
  (Join-Path $sdk 'emulator')
)
# Idempotent: drop any existing copies of our entries, then prepend them once.
$rest = @($env:PATH -split ';' | Where-Object { $_ -and ($new -notcontains $_) })
$env:PATH = (($new + $rest) -join ';')
