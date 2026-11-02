param(
    [Parameter(Mandatory=$true)][ValidatePattern('^[a-z0-9_]{4,20}$')][string]$LoginId,
    [ValidatePattern('^[a-z][a-z0-9_]{0,62}$')][string]$Schema = 'public'
)
$ErrorActionPreference = 'Stop'
# 기존 활성 회원에게만 권한을 준다. 계정·비밀번호 자동 생성 또는 첫 가입자 자동 승격은 하지 않는다.
$dbRoot = if ($env:VOICEDEAL_DB_ROOT) { $env:VOICEDEAL_DB_ROOT } else { Join-Path $env:USERPROFILE '.voicedeal/postgresql-18' }
$credential = Import-Clixml (Join-Path $dbRoot 'app.credential.xml')
$previous = $env:PGPASSWORD
try {
    $env:PGPASSWORD = $credential.GetNetworkCredential().Password
    $sql = @'
BEGIN;
SET LOCAL search_path TO :"schema";
SELECT set_config('voicedeal.bootstrap_login', :'login', true);
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM users WHERE login_id=current_setting('voicedeal.bootstrap_login') AND status='ACTIVE') THEN
    RAISE EXCEPTION 'Existing active account required; nothing changed';
  END IF;
END $$;
UPDATE users SET role='ADMIN', updated_at=now()
WHERE login_id=current_setting('voicedeal.bootstrap_login') AND status='ACTIVE';
SELECT id, login_id, role FROM users WHERE login_id=current_setting('voicedeal.bootstrap_login');
COMMIT;
'@
    $sql | & (Join-Path $dbRoot 'runtime/pgsql/bin/psql.exe') -X -w -h 127.0.0.1 -p 5432 -U voicedeal -d voicedeal -v ON_ERROR_STOP=1 -v "schema=$Schema" -v "login=$LoginId"
    if ($LASTEXITCODE -ne 0) { throw 'Administrator grant failed. Verify database/schema and existing account.' }
} finally { $env:PGPASSWORD = $previous }
