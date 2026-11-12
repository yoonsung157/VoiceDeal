param(
    [ValidateSet('package', 'setup', 'deploy', 'rollback', 'status', 'unlock', 'error-reports', 'error-report-images')]
    [string]$Action = 'deploy',
    # error-reports: how many recent reports to print, and whether to include resolved ones.
    [int]$Limit = 20,
    [switch]$All,
    # error-report-images: which report, and the local folder to save its photos in.
    [long]$ReportId,
    [string]$OutDir = (Join-Path ([IO.Path]::GetTempPath()) 'voicedeal-report-images'),
    [string]$HostName,
    [string]$KeyPath,
    [string]$Domain,
    [string]$User = 'ubuntu'
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
# In a git worktree the Git-ignored files (.env.deploy, .tools) stay in the main clone, so look there too.
$sharedRoot = $root
$commonDir = git -C $root rev-parse --path-format=absolute --git-common-dir 2>$null
if ($LASTEXITCODE -eq 0 -and $commonDir) { $sharedRoot = Split-Path -Parent $commonDir }
function Find-Local([string]$Relative) {
    foreach ($base in @($root, $sharedRoot)) {
        $path = Join-Path $base $Relative
        if (Test-Path -LiteralPath $path) { return $path }
    }
    return Join-Path $root $Relative
}

# Settings come from parameters, then environment variables, then the Git-ignored .env.deploy file.
$deployFile = Find-Local '.env.deploy'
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
    $local = Get-ChildItem -Directory (Find-Local '.tools/jdk21') -Filter 'jdk-21*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if (!$local) { throw 'Java 21 not found. Set JAVA_HOME to a Java 21 installation.' }
    $env:JAVA_HOME = $local.FullName
}
function Sync-FrontendPackages([string]$Frontend) {
    # Build from exactly what package-lock.json at origin/main says. Reinstall (npm ci) only when the installed
    # packages differ: other sessions' worktrees link to this node_modules, so wiping it on every deploy would
    # break their dev servers (2026-11-11 review 20).
    $check = "const a=require('./package-lock.json').packages||{};let b={};try{b=require('./node_modules/.package-lock.json').packages||{}}catch(e){}" +
        "const bad=Object.keys(a).filter(k=>k&&a[k].version&&!(a[k].optional&&!b[k])&&(!b[k]||b[k].version!==a[k].version));" +
        "if(bad.length)console.log(bad.slice(0,5).join(' '));process.exit(bad.length?1:0)"
    Push-Location $Frontend
    try {
        $previous = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try { node -e $check 2>$null | Out-Null } finally { $ErrorActionPreference = $previous }
        if ($LASTEXITCODE -ne 0) {
            Write-Host 'Installed frontend packages differ from package-lock.json; running npm ci.'
            Invoke-Native { npm ci } 'npm ci failed.'
        }
    } finally { Pop-Location }
}
function New-Release {
    $frontend = Join-Path $root 'frontend'
    Sync-FrontendPackages $frontend
    Invoke-Native { npm --prefix $frontend run build } 'Frontend build failed.'
    Invoke-Native { npm --prefix $frontend test } 'Frontend tests failed.'
    Use-Java21
    # DB tests (migrations, settlement, chip totals) only run when TEST_DB_URL is set and are skipped otherwise,
    # so start the local test DB and load its settings here instead of relying on the caller's shell.
    $localDb = Join-Path $root 'scripts/local-db.ps1'
    & $localDb test-db | Out-Null
    & $localDb test-env | Out-Null
    if (!$env:TEST_DB_URL) { throw 'Test DB settings are missing, so DB tests would be skipped. Run scripts/local-db.ps1 init first.' }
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
# Several sessions share this repository, so a deploy must ship exactly origin/main with nothing else mixed in.
function Assert-DeployableMain {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        git -C $root fetch -q origin main 2>&1 | Out-Host
        Assert-NativeSuccess 'git fetch origin main failed.'
        $head = (git -C $root rev-parse HEAD).Trim()
        $main = (git -C $root rev-parse origin/main).Trim()
        # Tracked changes anywhere, plus untracked files where the build would pick them up.
        $dirty = @(git -C $root status --porcelain --untracked-files=all -- . | Where-Object {
            $_ -notmatch '^\?\? ' -or $_ -match '^\?\? (frontend|backend|infra|scripts)/'
        })
    } finally { $ErrorActionPreference = $previous }
    if ($dirty.Count) {
        throw "Deploy stopped: uncommitted changes in $root`n$($dirty -join "`n")`nCommit them or deploy from a clean checkout of main."
    }
    if ($head -ne $main) {
        throw "Deploy stopped: this checkout is at $($head.Substring(0, 7)), but origin/main is $($main.Substring(0, 7)). Push to main and deploy from an up-to-date main."
    }
    Write-Host "Deploying origin/main $($main.Substring(0, 7))"
}

# Only one deploy or rollback runs at a time. The lock lives in /run/lock on the server, which a reboot clears.
$lockDir = '/run/lock/voicedeal-deploy'
function Enter-DeployLock([string]$What) {
    $options = Get-SshOptions
    $sha = (git -C $root rev-parse --short HEAD 2>$null)
    $owner = "$What $sha from $env:COMPUTERNAME/$(Split-Path -Leaf $root) at $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
    $command = "sudo mkdir $lockDir 2>/dev/null && echo '$owner' | sudo tee $lockDir/owner >/dev/null || { cat $lockDir/owner 2>/dev/null; exit 3; }"
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { $output = ssh @options "$User@$HostName" $command 2>&1 } finally { $ErrorActionPreference = $previous }
    if ($LASTEXITCODE -eq 3) {
        throw "Deploy stopped: another deploy is running ($($output -join ' ')). If it is stale, run: scripts/deploy-lightsail.ps1 unlock"
    }
    Assert-NativeSuccess "Could not take the deploy lock: $($output -join ' ')"
}
function Exit-DeployLock {
    $options = Get-SshOptions
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { ssh @options "$User@$HostName" "sudo rm -rf $lockDir" 2>&1 | Out-Null } finally { $ErrorActionPreference = $previous }
    if ($LASTEXITCODE -ne 0) { Write-Warning "Could not release the deploy lock; run: scripts/deploy-lightsail.ps1 unlock" }
}

function Test-PublicHealth {
    if (!$Domain) { Write-Host 'No domain set; skipped public HTTPS check.'; return }
    $url = "https://$Domain/api/health"
    # The server-side health was already UP, so a public failure is usually Caddy/DNS/network. Retry a few
    # times, then stop with a clear next step instead of silently leaving it (2026-11-11 review 20).
    for ($attempt = 1; $attempt -le 4; $attempt++) {
        try {
            $response = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 30
            if ($response.StatusCode -eq 200) { Write-Host "Public health OK: $url"; return }
        } catch { Write-Host "Public health attempt $attempt failed: $($_.Exception.Message)" }
        if ($attempt -lt 4) { Start-Sleep -Seconds 10 }
    }
    throw "Public health check failed: $url. The new version is installed and UP on the server. Check Caddy (./scripts/deploy-lightsail.ps1 status); to go back run ./scripts/deploy-lightsail.ps1 rollback."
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
        Assert-DeployableMain
        Enter-DeployLock 'deploy'
        try {
            $stage = New-Release
            $remote = '/tmp/voicedeal-release-' + (Get-Date -Format 'yyyyMMddHHmmss')
            Copy-ToRemote $stage $remote
            Invoke-Remote "sudo voicedeal-install-release '$remote'"
            Test-PublicHealth
        } finally { Exit-DeployLock }
    }
    'rollback' {
        Assert-Remote
        Enter-DeployLock 'rollback'
        try {
            Invoke-Remote 'sudo voicedeal-install-release --rollback'
            Test-PublicHealth
        } finally { Exit-DeployLock }
    }
    'unlock' {
        Assert-Remote
        Invoke-Remote "cat $lockDir/owner 2>/dev/null || echo 'No deploy lock.'; sudo rm -rf $lockDir"
    }
    'error-reports' {
        # Read-only: prints recent member error reports from the production DB as one JSON object per line.
        Assert-Remote
        $where = if ($All) { '' } else { 'WHERE r.resolved_at IS NULL' }
        $sql = "SELECT row_to_json(t) FROM (SELECT r.id, r.created_at, u.login_id, r.route, r.message, r.app_version, r.user_agent, " +
            "r.client_errors, r.resolved_at, (SELECT count(*) FROM error_report_images i WHERE i.report_id = r.id) AS image_count " +
            "FROM error_reports r JOIN users u ON u.id = r.user_id $where ORDER BY r.id DESC LIMIT $([Math]::Max(1, [Math]::Min($Limit, 200)))) t;"
        # Base64 keeps the SQL quotes intact through PowerShell, ssh and the remote shell.
        $encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($sql))
        Invoke-Remote "echo $encoded | base64 -d | sudo -u postgres psql -d voicedeal -X -q -At -v ON_ERROR_STOP=1"
    }
    'error-report-images' {
        # Read-only: saves the photos attached to one error report as <OutDir>/report-<id>-<n>.<ext>.
        Assert-Remote
        if ($ReportId -le 0) { throw 'Pass -ReportId <id> (see error-reports).' }
        $sql = "SELECT position || '|' || mime_type || '|' || encode(data, 'base64') FROM error_report_images WHERE report_id = $ReportId ORDER BY position;"
        $encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($sql))
        $options = Get-SshOptions
        # psql wraps long base64 output at 76 characters; join the lines back per image.
        $raw = (ssh @options "$User@$HostName" "echo $encoded | base64 -d | sudo -u postgres psql -d voicedeal -X -q -At -v ON_ERROR_STOP=1") -join "`n"
        Assert-NativeSuccess 'Reading report images failed.'
        New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
        $saved = @()
        foreach ($record in ($raw -split "`n(?=\d+\|image/)")) {
            if ($record -notmatch '^(\d+)\|(image/(jpeg|png|webp))\|([\s\S]+)$') { continue }
            $ext = @{ 'jpeg' = 'jpg'; 'png' = 'png'; 'webp' = 'webp' }[$Matches[3]]
            $file = Join-Path $OutDir "report-$ReportId-$($Matches[1]).$ext"
            [IO.File]::WriteAllBytes($file, [Convert]::FromBase64String(($Matches[4] -replace '\s', '')))
            $saved += $file
        }
        if ($saved.Count) { $saved } else { Write-Host "No photos on report $ReportId." }
    }
    'status' {
        Assert-Remote
        Invoke-Remote 'systemctl is-active voicedeal caddy postgresql; curl -fsS http://127.0.0.1:8080/actuator/health; echo; df -h / | tail -1; free -m | sed -n 2p'
        Test-PublicHealth
    }
}
