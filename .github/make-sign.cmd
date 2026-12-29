@echo off
chcp 65001 >nul
title joassam sign
set "SELF=%~f0"
powershell -NoProfile -ExecutionPolicy Bypass -Command "$t=[IO.File]::ReadAllText($env:SELF,[Text.Encoding]::UTF8); & ([ScriptBlock]::Create($t.Substring($t.IndexOf([string][char]35+[char]35+[char]80+[char]83)+4)))"
echo.
pause
exit /b
##PS
$ErrorActionPreference = 'Stop'
$repo = 'jojojojojo2243-del/joassam-floating'
$dir  = if ($env:SIGN_DIR) { $env:SIGN_DIR } else { 'D:\조아저씨쌈_앱서명' }
$ks = 'joassam-new.ks'; $pf = 'password.txt'; $tmp = 'tmp-b64.txt'
function Stop-Here($m) { Write-Host ''; Write-Host "멈췄어요: $m" -ForegroundColor Red; exit 1 }
try {
  Write-Host '플로팅 앱의 새 서명을 만들고 GitHub에 등록해요. 비밀번호는 화면에 나오지 않아요.'
  Write-Host ''
  # 1. 필요한 프로그램
  $kt = (Get-Command keytool -ErrorAction SilentlyContinue).Source
  if (-not $kt) {
    $places = @("$env:JAVA_HOME\bin\keytool.exe", "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe", "$env:ProgramFiles\Java\*\bin\keytool.exe", "$env:ProgramFiles\Eclipse Adoptium\*\bin\keytool.exe", "$env:ProgramFiles\Microsoft\jdk*\bin\keytool.exe", "$env:ProgramFiles\Zulu\*\bin\keytool.exe")
    $kt = $places | ForEach-Object { Get-Item $_ -ErrorAction SilentlyContinue } | Select-Object -First 1 -ExpandProperty FullName
  }
  if (-not $kt) { Stop-Here '자바의 keytool 프로그램을 못 찾았어요. 바뀐 것은 없어요.' }
  if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { Stop-Here 'GitHub 프로그램(gh)을 못 찾았어요. 바뀐 것은 없어요.' }
  # 2. 이미 등록돼 있으면 덮어쓰지 않음
  $names = @(& gh secret list -R $repo)
  if ($LASTEXITCODE -ne 0) { Stop-Here 'GitHub에 연결하지 못했어요. 인터넷과 로그인을 확인해 주세요. 바뀐 것은 없어요.' }
  if ($names -match '^SIGN_KS_') { Stop-Here 'GitHub에 새 서명이 이미 등록돼 있어요. 덮어쓰지 않았어요.' }
  # 3. 서명 파일 만들기 (이미 만든 것이 있으면 그것을 씀)
  if (-not (Test-Path $dir)) { New-Item -ItemType Directory $dir | Out-Null }
  Set-Location $dir
  $hasK = Test-Path $ks; $hasP = Test-Path $pf
  if ($hasK -ne $hasP) { Stop-Here "$dir 폴더에 서명 파일과 비밀번호 중 하나만 있어요. 아무것도 바꾸지 않았어요." }
  if (-not $hasK) {
    $abc = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create(); $b = New-Object byte[] 1; $pw = ''
    while ($pw.Length -lt 36) { $rng.GetBytes($b); if ($b[0] -lt 228) { $pw += $abc[$b[0] % 57] } }
    [IO.File]::WriteAllText((Join-Path $dir $pf), $pw, [Text.Encoding]::ASCII)
    $env:NEW_PW = $pw; $pw = $null
    $ErrorActionPreference = 'Continue'
    & $kt -genkeypair -keystore $ks -storetype PKCS12 -storepass:env NEW_PW -alias joassam -keyalg RSA -keysize 3072 -validity 20000 -dname 'CN=Joassam, O=Joassam, C=KR' 2>&1 | Out-Null
    $ErrorActionPreference = 'Stop'
    if (-not (Test-Path $ks)) { Stop-Here '서명 파일을 만들지 못했어요. GitHub에는 아무것도 넣지 않았어요.' }
    Write-Host '1) 새 서명 파일을 만들었어요.'
  } else {
    $env:NEW_PW = [IO.File]::ReadAllText((Join-Path $dir $pf)).Trim()
    Write-Host '1) 전에 만든 서명 파일을 그대로 써요.'
  }
  # 4. 열리는지 확인
  $ErrorActionPreference = 'Continue'
  & $kt -list -keystore $ks -storepass:env NEW_PW -alias joassam 2>&1 | Out-Null
  $code = $LASTEXITCODE; $env:NEW_PW = $null
  $ErrorActionPreference = 'Stop'
  if ($code -ne 0) { Stop-Here '서명 파일이 비밀번호로 열리지 않아요. GitHub에는 아무것도 넣지 않았어요.' }
  Write-Host '2) 비밀번호로 잘 열려요.'
  # 5. GitHub 비밀값에 넣기 (값은 파일로만 넘기고 화면에 안 나옴)
  [IO.File]::WriteAllText((Join-Path $dir $tmp), [Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $dir $ks))), [Text.Encoding]::ASCII)
  $ok = $true
  try {
    foreach ($x in @(@('SIGN_KS_PW', $pf), @('SIGN_KS_B64', $tmp))) {
      if ($env:SIGN_TEST) { & sh -c "gh secret set $($x[0]) -R $repo < '$($x[1])' > /dev/null" }
      else { & cmd /c "gh secret set $($x[0]) -R $repo < `"$($x[1])`" > nul" }
      if ($LASTEXITCODE -ne 0) { $ok = $false }
    }
  } finally { Remove-Item (Join-Path $dir $tmp) -ErrorAction SilentlyContinue }
  $names = @(& gh secret list -R $repo)
  if (-not $ok -or @($names -match '^SIGN_KS_(PW|B64)\b').Count -ne 2) { Stop-Here "GitHub 등록이 끝나지 않았어요. 서명 파일은 $dir 에 있어요. 지우지 말고 채팅에 알려 주세요." }
  Write-Host '3) GitHub에 등록했어요.'
  Write-Host ''
  Write-Host "다 됐어요! $dir 폴더를 USB에 한 벌 복사해 두고, 채팅에 '했어' 라고 알려 주세요." -ForegroundColor Green
  Write-Host '이 폴더는 남에게 보내면 안 돼요.'
} catch { Stop-Here $_.Exception.Message }
