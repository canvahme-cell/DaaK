<#
.SYNOPSIS
  ONE-TIME setup: creates the Daak release signing key and puts it (plus, if you agree, the
  live-lookup settings from local.properties) into GitHub Actions secrets.

.DESCRIPTION
  Run it yourself on the laptop, in PowerShell:
    powershell -ExecutionPolicy Bypass -File G:\Antigravity\bd-lookup-app\android-dialer\tools\setup-release-signing.ps1

  What it creates:
    %USERPROFILE%\.daak-keys\daak-release.jks        the signing key   (BACK THIS FOLDER UP!)
    %USERPROFILE%\.daak-keys\signing.properties      key passwords, used by Gradle on this laptop
    GitHub secrets on the repo:
      BD_RELEASE_KEYSTORE_BASE64, BD_RELEASE_STORE_PASSWORD, BD_RELEASE_KEY_ALIAS, BD_RELEASE_KEY_PASSWORD
      BD_UPSTREAM_BASEURL, BD_UPSTREAM_SIGNSALT, BD_UPSTREAM_AESPASSWORD, BD_UPSTREAM_PROXIES (optional)

  Safe to run again: an existing key is reused, never replaced. Passwords are generated randomly
  and never printed.
#>
param(
  [string]$Repo = "canvahme-cell/DaaK",
  [switch]$SkipUpstream
)
$ErrorActionPreference = "Stop"

function Write-Step([string]$msg) {
  Write-Host ""
  Write-Host "==> $msg" -ForegroundColor Cyan
}

function Find-Keytool {
  $candidates = @()
  if ($env:JAVA_HOME) { $candidates += (Join-Path $env:JAVA_HOME "bin\keytool.exe") }
  $cmd = Get-Command keytool -ErrorAction SilentlyContinue
  if ($cmd) { $candidates += $cmd.Source }
  $candidates += "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"
  foreach ($c in $candidates) {
    if ($c -and (Test-Path $c)) { return $c }
  }
  throw "keytool not found. Install JDK 17 (Eclipse Temurin) or Android Studio first."
}

function New-RandomPassword([int]$length = 32) {
  $chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789".ToCharArray()
  $bytes = New-Object byte[] $length
  $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
  $rng.GetBytes($bytes)
  $rng.Dispose()
  return -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })
}

function Read-PropertiesFile([string]$path) {
  $map = @{}
  foreach ($line in (Get-Content -LiteralPath $path)) {
    if ($line -match '^\s*[#!]') { continue }
    if ($line -match '^\s*([^=:\s]+)\s*[=:]\s*(.*)$') {
      $value = $matches[2].Trim().Replace('\:', ':').Replace('\=', '=').Replace('\\', '\')
      $map[$matches[1]] = $value
    }
  }
  return $map
}

# Sends the value through stdin (never on the command line) so it does not show up in process lists.
function Set-GhSecret([string]$name, [string]$value) {
  if ([string]::IsNullOrEmpty($value)) {
    Write-Host "   skipped $name (empty)" -ForegroundColor DarkYellow
    return
  }
  $tmp = [System.IO.Path]::GetTempFileName()
  try {
    [System.IO.File]::WriteAllText($tmp, $value)
    $p = Start-Process -FilePath "gh" -ArgumentList @("secret", "set", $name, "--repo", $Repo) `
      -RedirectStandardInput $tmp -NoNewWindow -Wait -PassThru
    if ($p.ExitCode -ne 0) { throw "gh secret set $name failed (exit code $($p.ExitCode))" }
    Write-Host "   secret $name saved on GitHub" -ForegroundColor Green
  }
  finally {
    Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
  }
}

# ---------------------------------------------------------------------------------------------
Write-Step "Checking tools"
if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
  throw "GitHub CLI (gh) not found. Install it from https://cli.github.com and then run: gh auth login"
}
$keytool = Find-Keytool
Write-Host "   keytool: $keytool"

# Only the repo OWNER account may save secrets on a personal repo.
# (Windows PowerShell 5.1 turns redirected stderr into errors, so relax the error mode for gh calls.)
function Test-RepoAdmin {
  $ErrorActionPreference = "Continue"
  $admin = & gh api "repos/$Repo" --jq ".permissions.admin" 2>$null
  return ("$admin".Trim() -eq "true")
}
if (-not (Test-RepoAdmin)) {
  $owner = $Repo.Split("/")[0]
  Write-Host ""
  Write-Host "   The GitHub account logged in on this laptop cannot save secrets on $Repo." -ForegroundColor Yellow
  Write-Host "   Log in as the OWNER of the repo: $owner" -ForegroundColor Yellow
  Write-Host "   (Answer: GitHub.com -> HTTPS -> Yes -> Login with a web browser, then copy the code into the browser.)"
  & gh auth login --hostname github.com
  if (-not (Test-RepoAdmin)) {
    throw "Still not the owner of $Repo. Run 'gh auth switch' and pick $owner, or 'gh auth login' as $owner, then run this script again."
  }
}
Write-Host "   GitHub account can manage $Repo" -ForegroundColor Green

$keyDir = Join-Path $env:USERPROFILE ".daak-keys"
$jks = Join-Path $keyDir "daak-release.jks"
$propsFile = Join-Path $keyDir "signing.properties"
$alias = "daak"

if (Test-Path -LiteralPath $jks) {
  Write-Step "Existing signing key found: $jks (reusing it, NOT creating a new one)"
  if (-not (Test-Path -LiteralPath $propsFile)) {
    throw "The key exists but $propsFile is missing. Restore both files from your backup."
  }
  $props = Read-PropertiesFile $propsFile
  $password = $props["storePassword"]
  $alias = $props["keyAlias"]
}
else {
  Write-Step "Creating a new release signing key"
  New-Item -ItemType Directory -Force -Path $keyDir | Out-Null
  $password = New-RandomPassword
  & $keytool -genkeypair -noprompt -keystore $jks -storetype PKCS12 -alias $alias `
    -keyalg RSA -keysize 4096 -validity 10000 `
    -storepass $password -keypass $password `
    -dname "CN=Daak, OU=Android, O=Daak, C=BD"
  if ($LASTEXITCODE -ne 0) { throw "keytool failed to create the key" }
  $storePath = $jks.Replace('\', '/')
  $content = "# Daak release signing key settings. KEEP PRIVATE. Back up together with daak-release.jks.`r`n" +
    "storeFile=$storePath`r`n" +
    "storePassword=$password`r`n" +
    "keyAlias=$alias`r`n" +
    "keyPassword=$password`r`n"
  [System.IO.File]::WriteAllText($propsFile, $content)
  Write-Host "   created $jks" -ForegroundColor Green
  Write-Host "   created $propsFile" -ForegroundColor Green
}

Write-Step "Saving the signing key in GitHub secrets ($Repo)"
$b64 = [Convert]::ToBase64String([System.IO.File]::ReadAllBytes($jks))
Set-GhSecret "BD_RELEASE_KEYSTORE_BASE64" $b64
Set-GhSecret "BD_RELEASE_STORE_PASSWORD" $password
Set-GhSecret "BD_RELEASE_KEY_ALIAS" $alias
Set-GhSecret "BD_RELEASE_KEY_PASSWORD" $password

if (-not $SkipUpstream) {
  $lp = Join-Path (Split-Path -Parent $PSScriptRoot) "local.properties"
  if (Test-Path -LiteralPath $lp) {
    Write-Step "Live caller-ID lookup settings (optional)"
    Write-Host "   local.properties on this laptop has the live-lookup settings (bd.upstream.*)."
    Write-Host "   Copy them to GitHub secrets so APKs built on GitHub also have live lookup?"
    Write-Host "   (Without them, GitHub-built APKs work fully offline but show no online caller ID.)"
    $answer = Read-Host "   Type Y and press Enter for YES, or just press Enter for NO"
    if ($answer -match '^[Yy]') {
      $up = Read-PropertiesFile $lp
      Set-GhSecret "BD_UPSTREAM_BASEURL" $up["bd.upstream.baseUrl"]
      Set-GhSecret "BD_UPSTREAM_SIGNSALT" $up["bd.upstream.signSalt"]
      Set-GhSecret "BD_UPSTREAM_AESPASSWORD" $up["bd.upstream.aesPassword"]
      Set-GhSecret "BD_UPSTREAM_PROXIES" $up["bd.upstream.proxies"]
    }
    else {
      Write-Host "   skipped live-lookup secrets"
    }
  }
}

Write-Step "Starting the first signed build on GitHub"
& gh workflow run android-release.yml --repo $Repo --ref main
if ($LASTEXITCODE -eq 0) {
  Write-Host "   Started. In about 10 minutes the APK appears at: https://github.com/$Repo/releases" -ForegroundColor Green
}
else {
  Write-Host "   Could not start it automatically. Open https://github.com/$Repo/actions and press 'Run workflow'." -ForegroundColor DarkYellow
}

Write-Step "Done"
Write-Host "IMPORTANT: back up the folder $keyDir (Google Drive, pen drive...)." -ForegroundColor Yellow
Write-Host "If daak-release.jks is lost, new APKs can never update the installed app again." -ForegroundColor Yellow
Start-Process explorer.exe $keyDir
