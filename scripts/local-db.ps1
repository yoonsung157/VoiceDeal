param(
    [ValidateSet('init', 'start', 'stop', 'status', 'env', 'verify', 'test-db', 'test-env')]
    [string]$Action = 'status'
)
$ErrorActionPreference = 'Stop'
# Outside AppData on purpose: MSIX-packaged apps (e.g. Codex) silently redirect AppData writes into their own package folder.
$dbRoot = if ($env:VOICEDEAL_DB_ROOT) { $env:VOICEDEAL_DB_ROOT } else { Join-Path $env:USERPROFILE '.voicedeal/postgresql-18' }
$bin = Join-Path $dbRoot 'runtime/pgsql/bin'
$data = Join-Path $dbRoot 'data'
$adminFile = Join-Path $dbRoot 'admin.credential.xml'
$appFile = Join-Path $dbRoot 'app.credential.xml'
$ctl = Join-Path $bin 'pg_ctl.exe'

function Assert-NativeSuccess([string]$Message) {
    if ($LASTEXITCODE -ne 0) { throw $Message }
}
function Get-DbCredential([string]$Path, [string]$User) {
    if (!(Test-Path -LiteralPath $Path)) {
        $bytes = New-Object byte[] 32
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $password = ([BitConverter]::ToString($bytes)).Replace('-', '')
        $secure = ConvertTo-SecureString $password -AsPlainText -Force
        [pscredential]::new($User, $secure) | Export-Clixml -LiteralPath $Path
    }
    return Import-Clixml -LiteralPath $Path
}
function Start-LocalDatabase {
    if (!(Test-Path (Join-Path $data 'PG_VERSION'))) { throw 'Run init first.' }
    & $ctl status -D $data *> $null
    if ($LASTEXITCODE -eq 0) { return }
    & $ctl start -D $data -l (Join-Path $dbRoot 'postgres.log') -w -t 30
    Assert-NativeSuccess 'PostgreSQL start failed. Check postgres.log; existing databases are never overwritten.'
}
function Invoke-AdminSql([string]$Sql) {
    $credential = Import-Clixml -LiteralPath $adminFile
    $previous = $env:PGPASSWORD
    try {
        $env:PGPASSWORD = $credential.GetNetworkCredential().Password
        $Sql | & (Join-Path $bin 'psql.exe') -X -w -h 127.0.0.1 -p 5432 -U voicedeal_admin -d postgres -v ON_ERROR_STOP=1
        Assert-NativeSuccess 'Database provisioning failed.'
    } finally { $env:PGPASSWORD = $previous }
}

if (!(Test-Path $ctl)) { throw "PostgreSQL 18 ZIP runtime is required at $bin. See the development guide in docs/." }
switch ($Action) {
    'init' {
        # Limit local data/credential access to this Windows account and SYSTEM.
        $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
        & icacls.exe $dbRoot /inheritance:r /grant:r "*${sid}:(OI)(CI)F" '*S-1-5-18:(OI)(CI)F' | Out-Null
        Assert-NativeSuccess 'Could not restrict local DB directory permissions.'
        if ((Test-Path (Join-Path $data 'PG_VERSION')) -and (!(Test-Path $adminFile) -or !(Test-Path $appFile))) {
            throw 'Existing cluster is missing credentials. Restore the credential files; do not reinitialize.'
        }
        $admin = Get-DbCredential $adminFile 'voicedeal_admin'
        $app = Get-DbCredential $appFile 'voicedeal'
        if (!(Test-Path (Join-Path $data 'PG_VERSION'))) {
            if ((Test-Path $data) -and @(Get-ChildItem $data -Force).Count -gt 0) {
                throw 'Nonempty data directory without PG_VERSION. Inspect it manually; no automatic deletion.'
            }
            $pwFile = Join-Path $dbRoot ('init-' + [guid]::NewGuid().ToString('N') + '.pw')
            try {
                [IO.File]::WriteAllText($pwFile, $admin.GetNetworkCredential().Password, [Text.UTF8Encoding]::new($false))
                & (Join-Path $bin 'initdb.exe') -D $data -U voicedeal_admin --encoding=UTF8 --locale=C --auth=scram-sha-256 "--pwfile=$pwFile"
                Assert-NativeSuccess 'initdb failed.'
            } finally {
                if (Test-Path -LiteralPath $pwFile) { Remove-Item -LiteralPath $pwFile }
            }
            Add-Content (Join-Path $data 'postgresql.conf') "`nlisten_addresses = '127.0.0.1'`nport = 5432`npassword_encryption = 'scram-sha-256'"
        }
        Start-LocalDatabase
        # Generated password is hex; quote defensively if credential storage changes later.
        $password = $app.GetNetworkCredential().Password.Replace("'", "''")
        $sql = @"
SELECT 'CREATE ROLE voicedeal LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD ''$password'''
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'voicedeal')
\gexec
SELECT 'CREATE DATABASE voicedeal OWNER voicedeal'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'voicedeal')
\gexec
"@
        Invoke-AdminSql $sql
        Write-Output 'Local database provisioned. Credentials are Windows-user encrypted outside the repository.'
    }
    'start' { Start-LocalDatabase }
    'stop' {
        & $ctl status -D $data *> $null
        if ($LASTEXITCODE -eq 0) {
            & $ctl stop -D $data -m fast -w -t 30
            Assert-NativeSuccess 'PostgreSQL stop failed.'
        } else { Write-Output 'Database is already stopped.' }
    }
    'status' { & $ctl status -D $data }
    'env' {
        $credential = Import-Clixml -LiteralPath $appFile
        $env:DB_URL = 'jdbc:postgresql://127.0.0.1:5432/voicedeal'
        $env:DB_USER = 'voicedeal'
        $env:DB_PASSWORD = $credential.GetNetworkCredential().Password
        Write-Output 'DB environment variables loaded in this PowerShell process (password not printed).'
    }
    'test-db' {
        # Separate database for migration/constraint tests. Tests use throwaway schemas; the dev DB is never touched.
        Start-LocalDatabase
        $sql = @"
SELECT 'CREATE DATABASE voicedeal_test OWNER voicedeal'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'voicedeal_test')
\gexec
"@
        Invoke-AdminSql $sql
        Write-Output 'Test database voicedeal_test is ready (existing data kept).'
    }
    'test-env' {
        $credential = Import-Clixml -LiteralPath $appFile
        $env:TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:5432/voicedeal_test'
        $env:TEST_DB_USER = 'voicedeal'
        $env:TEST_DB_PASSWORD = $credential.GetNetworkCredential().Password
        Write-Output 'Test DB environment variables loaded in this PowerShell process (password not printed).'
    }
    'verify' {
        $credential = Import-Clixml -LiteralPath $appFile
        $previous = $env:PGPASSWORD
        try {
            $env:PGPASSWORD = $credential.GetNetworkCredential().Password
            & (Join-Path $bin 'psql.exe') -X -w -h 127.0.0.1 -p 5432 -U voicedeal -d voicedeal -v ON_ERROR_STOP=1 -c 'SELECT current_database(), current_user; SELECT rolname, rolsuper, rolcreatedb, rolcreaterole FROM pg_roles WHERE rolname = current_user; SHOW listen_addresses;'
            Assert-NativeSuccess 'Application database connection failed.'
            $probe = @'
BEGIN;
CREATE TEMP TABLE voicedeal_connection_probe (id integer PRIMARY KEY, value text NOT NULL);
INSERT INTO voicedeal_connection_probe VALUES (1, 'connection-ok');
DO $$ BEGIN
  IF (SELECT value FROM voicedeal_connection_probe WHERE id = 1) <> 'connection-ok' THEN
    RAISE EXCEPTION 'Read/write probe failed';
  END IF;
END $$;
ROLLBACK;
'@
            $probe | & (Join-Path $bin 'psql.exe') -X -w -h 127.0.0.1 -p 5432 -U voicedeal -d voicedeal -v ON_ERROR_STOP=1
            Assert-NativeSuccess 'Transactional read/write probe failed.'
        } finally { $env:PGPASSWORD = $previous }
    }
}
