param(
    [ValidateSet('package', 'setup', 'deploy', 'rollback', 'status')]
    [string]$Action = 'deploy',
    [string]$HostName,
    [string]$KeyPath,
    [string]$Domain,
    [string]$User = 'ubuntu'
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

# Settings come from parameters, then environment variables, then the Git-ignored .env.deploy file.
$deployFile = Join-Path $root '.env.deploy'
$fileSettings = @{}
if (Test-Path -LiteralPath $deployFile) {
    foreach ($line in Get-Content -LiteralPath $deployFile) {
        if ($line -match '^\s*([A-Z_]+)\s*=\s*(.*?)\s*$') { $fileSettings[$Matches[1]] = $Matches[2] }
    }
}
function Get-Setting([string]$Value, [string]$Name) {
    if ($Value) { return $Value }
    $fromEnv = [Environment]::GetEnvironmentVariable($Name)
    if ($fromEnv) { return $fromEnv }
    return $fileSettings[$Name]
}
$HostName = Get-Setting $HostName 'VOICEDEAL_DEPLOY_HOST'
$KeyPath = Get-Setting $KeyPath 'VOICEDEAL_DEPLOY_KEY'
$Domain = Get-Setting $Domain 'VOICEDEAL_DOMAIN'
# Without an own domain, sslip.io maps 1-2-3-4.sslip.io to 1.2.3.4 so Caddy can still get a real certificate.
if (!$Domain -and $HostName -match '^\d{1,3}(\.\d{1,3}){3}$') { $Domain = ($HostName -replace '\.', '-') + '.sslip.io' }

function Assert-NativeSuccess([string]$Message) {
    if ($LASTEXITCODE -ne 0) { throw $Message }
}
function Assert-Remote {
    if (!$HostName) { throw 'Set the server address: -HostName, VOICEDEAL_DEPLOY_HOST or .env.deploy.' }
    if (!$KeyPath -or !(Test-Path -LiteralPath $KeyPath)) { throw 'Set an existing SSH key file: -KeyPath, VOICEDEAL_DEPLOY_KEY or .env.deploy.' }
}
function Get-SshOptions {
    return @('-i', $KeyPath, '-o', 'StrictHostKeyChecking=accept-new', '-o', 'BatchMode=yes')
}
# Windows PowerShell 5.1 turns redirected native stderr (apt warnings, progress) into terminating errors
# under 'Stop', so native tools run under 'Continue' and are judged by their exit code only.
function Invoke-Native([scriptblock]$Block, [string]$Message) {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $Block | Out-Host } finally { $ErrorActionPreference = $previous }
    Assert-NativeSuccess $Message
}
function Invoke-Remote([string]$Command) {
    $options = Get-SshOptions
    Invoke-Native { ssh @options "$User@$HostName" $Command } "Remote command failed: $Command"
}
function Copy-ToRemote([string]$Source, [string]$Target) {
    $options = Get-SshOptions
    Invoke-Remote "if [ -e '$Target' ]; then chmod -R u+rwX '$Target'; rm -rf '$Target'; fi"
    Invoke-Native { scp @options -r -q $Source "${User}@${HostName}:$Target" } "Upload failed: $Source"
    # Windows scp copies folders read-only (dr-x------); restore normal modes so cleanup works.
    Invoke-Remote "chmod -R u+rwX,go+rX '$Target'"
}
function Use-Java21 {
    $releaseFile = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'release' } else { $null }
    if ($releaseFile -and (Test-Path -LiteralPath $releaseFile) -and (Select-String -LiteralPath $releaseFile -Pattern 'JAVA_VERSION="21' -Quiet)) { return }
    $local = Get-ChildItem -Directory (Join-Path $root '.tools/jdk21') -Filter 'jdk-21*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if (!$local) { throw 'Java 21 not found. Set JAVA_HOME to a Java 21 installation.' }
    $env:JAVA_HOME = $local.FullName
}
function New-Release {
    $frontend = Join-Path $root 'frontend'
    Invoke-Native { npm --prefix $frontend run build } 'Frontend build failed.'
    Invoke-Native { npm --prefix $frontend test } 'Frontend tests failed.'
    Use-Java21
    Push-Location (Join-Path $root 'backend')
    try {
        Invoke-Native { .\mvnw.cmd -q package } 'Backend build or tests failed.'
    } finally { Pop-Location }

    $jar = Get-ChildItem (Join-Path $root 'backend/target') -Filter 'backend-*.jar' | Where-Object { $_.Name -notlike '*-plain.jar' } | Select-Object -First 1
    if (!$jar) { throw 'Backend jar not found in backend/target.' }
    $stage = Join-Path $root 'backend/target/release'
    if (Test-Path -LiteralPath $stage) { Remove-Item -LiteralPath $stage -Recurse -Force }
    New-Item -ItemType Directory -Path $stage | Out-Null
    Copy-Item -LiteralPath $jar.FullName -Destination (Join-Path $stage 'voicedeal.jar')
    Copy-Item -LiteralPath (Join-Path $root 'frontend/dist') -Destination (Join-Path $stage 'web') -Recurse
    Write-Host "Release ready: $stage"
    return $stage
}
function Test-PublicHealth {
    if (!$Domain) { Write-Host 'No domain set; skipped public HTTPS check.'; return }
    $url = "https://$Domain/api/health"
    $response = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 30
    if ($response.StatusCode -ne 200) { throw "Public health check failed: $url" }
    Write-Host "Public health OK: $url"
}

switch ($Action) {
    'package' { New-Release | Out-Null }
    'setup' {
        Assert-Remote
        if (!$Domain) { throw 'Set -Domain, VOICEDEAL_DOMAIN, or use the static IP as -HostName for an sslip.io domain.' }
        Copy-ToRemote (Join-Path $root 'infra/lightsail') '/tmp/voicedeal-setup'
        Invoke-Remote "sudo bash /tmp/voicedeal-setup/setup.sh '$Domain' && rm -rf /tmp/voicedeal-setup"
    }
    'deploy' {
        Assert-Remote
        $stage = New-Release
        $remote = '/tmp/voicedeal-release-' + (Get-Date -Format 'yyyyMMddHHmmss')
        Copy-ToRemote $stage $remote
        Invoke-Remote "sudo voicedeal-install-release '$remote'"
        Test-PublicHealth
    }
    'rollback' {
        Assert-Remote
        Invoke-Remote 'sudo voicedeal-install-release --rollback'
        Test-PublicHealth
    }
    'status' {
        Assert-Remote
        Invoke-Remote 'systemctl is-active voicedeal caddy postgresql; curl -fsS http://127.0.0.1:8080/actuator/health; echo; df -h / | tail -1; free -m | sed -n 2p'
        Test-PublicHealth
    }
}
