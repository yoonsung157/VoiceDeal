#!/usr/bin/env bash
# Lightsail Ubuntu 24.04 서버 최초 준비. 여러 번 실행해도 기존 DB·비밀번호를 덮어쓰지 않는다.
# 사용: sudo bash setup.sh <도메인>
set -euo pipefail

domain=${1:?도메인을 인자로 주세요. 예: 3-35-1-2.sslip.io}
here=$(cd "$(dirname "$0")" && pwd)
[[ $EUID -eq 0 ]] || { echo "root 권한(sudo)으로 실행하세요." >&2; exit 1; }
export DEBIAN_FRONTEND=noninteractive
# 새 서버는 부팅 직후 자동 업데이트가 apt 잠금을 잡고 있을 수 있어 잠금을 기다린다.
apt_get() { apt-get -o DPkg::Lock::Timeout=600 "$@"; }
# 이전 실행이 중간에 끊겼으면 남은 패키지 설정을 마무리한다.
dpkg --configure -a

# 2GB 메모리에 JVM과 PostgreSQL을 함께 올리므로 급한 메모리 부족에 대비한 스왑을 둔다.
if ! swapon --show | grep -q /swapfile; then
	fallocate -l 1G /swapfile
	chmod 600 /swapfile
	mkswap /swapfile
	swapon /swapfile
	grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

apt_get update
# rclone은 암호화한 백업을 Google Drive에 올린다(backup.sh).
apt_get install -y ca-certificates curl gnupg openssl postgresql-common openjdk-21-jre-headless rclone ufw

# 서버 자체 방화벽(2026-11-11 점검 ⑲). 클라우드 보안 그룹만 믿지 않고 SSH·HTTP·HTTPS(HTTP/3 포함)만 연다.
# SSH를 먼저 허용한 뒤 켜므로 지금 연결이 끊기지 않는다. 앱(8080)·DB(5432)는 원래 127.0.0.1에서만 받는다.
ufw allow OpenSSH
ufw allow 80/tcp
ufw allow 443/tcp
ufw allow 443/udp
ufw --force enable

# 로컬과 같은 PostgreSQL 18을 공식 PGDG 저장소에서 설치한다.
if [[ ! -f /etc/apt/sources.list.d/pgdg.sources && ! -f /etc/apt/sources.list.d/pgdg.list ]]; then
	/usr/share/postgresql-common/pgdg/apt.postgresql.org.sh -y
fi
if [[ ! -f /etc/apt/sources.list.d/caddy-stable.list ]]; then
	curl -1sLf https://dl.cloudsmith.io/public/caddy/stable/gpg.key | gpg --dearmor -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
	curl -1sLf https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt > /etc/apt/sources.list.d/caddy-stable.list
fi
apt_get update
apt_get install -y postgresql-18 caddy

id voicedeal &>/dev/null || useradd --system --home-dir /opt/voicedeal --shell /usr/sbin/nologin voicedeal
install -d -o root -g root -m 755 /opt/voicedeal /srv/voicedeal/web
install -d -o root -g root -m 700 /etc/voicedeal /var/backups/voicedeal
# 백업 결과(backup-status)는 서비스 사용자가 읽어 관리자 대시보드에 보여 준다.
install -d -o root -g root -m 755 /var/lib/voicedeal

# DB 비밀번호는 서버에서 무작위로 만들고 이 파일에만 둔다. 이미 있으면 그대로 쓴다.
env_file=/etc/voicedeal/voicedeal.env
if [[ ! -f $env_file ]]; then
	umask 077
	cat > "$env_file" <<ENV
DB_URL=jdbc:postgresql://127.0.0.1:5432/voicedeal
DB_USER=voicedeal
DB_PASSWORD=$(openssl rand -hex 32)
PORT=8080
ENV
fi
db_password=$(grep '^DB_PASSWORD=' "$env_file" | cut -d= -f2-)

systemctl enable --now postgresql
runuser -u postgres -- psql -X -v ON_ERROR_STOP=1 -v pw="$db_password" <<'SQL'
SELECT 'CREATE ROLE voicedeal LOGIN' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'voicedeal')\gexec
ALTER ROLE voicedeal PASSWORD :'pw';
SELECT 'CREATE DATABASE voicedeal OWNER voicedeal' WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'voicedeal')\gexec
SQL

sed "s/__DOMAIN__/$domain/" "$here/Caddyfile" > /etc/caddy/Caddyfile
# validate도 로그 파일을 만들므로 서비스와 같은 caddy 사용자로 실행한다(root 소유면 서비스가 열지 못한다).
install -d -o caddy -g caddy /var/log/caddy
chown -R caddy:caddy /var/log/caddy
runuser -u caddy -- caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
systemctl enable caddy
systemctl reload-or-restart caddy

install -o root -g root -m 644 "$here/voicedeal.service" /etc/systemd/system/voicedeal.service
install -o root -g root -m 755 "$here/install-release.sh" /usr/local/bin/voicedeal-install-release
install -o root -g root -m 755 "$here/backup.sh" /usr/local/bin/voicedeal-backup
install -o root -g root -m 755 "$here/restore-test.sh" /usr/local/bin/voicedeal-restore-test
# Drive에 올리는 백업의 암호화 비밀문구. 한 번 만들면 바꾸지 않는다(바꾸면 예전 백업을 풀 수 없음).
# 서버를 잃어도 복원할 수 있게 사본을 서버 밖(비밀번호 관리자 등)에 따로 보관한다(docs/개발가이드.md "서버 밖 백업").
[[ -s /etc/voicedeal/backup.pass ]] || (umask 077 && openssl rand -base64 48 | tr -d '
' > /etc/voicedeal/backup.pass)
# 매일 03:00 KST(18:00 UTC) DB 덤프.
echo '0 18 * * * root /usr/local/bin/voicedeal-backup >> /var/log/voicedeal-backup.log 2>&1' > /etc/cron.d/voicedeal-backup
# 매달 1일 04:00 KST(19:00 UTC) 서버 밖 사본으로 복원 시험(2026-11-11 점검 ⑩). 결과는 같은 로그에 남는다.
echo '0 19 1 * * root /usr/local/bin/voicedeal-restore-test --drive >> /var/log/voicedeal-backup.log 2>&1' > /etc/cron.d/voicedeal-restore-test
# 백업 로그가 끝없이 커지지 않게 주마다 돌려 8주치만 남긴다.
cat > /etc/logrotate.d/voicedeal-backup <<'ROTATE'
/var/log/voicedeal-backup.log {
	weekly
	rotate 8
	compress
	missingok
	notifempty
}
ROTATE
systemctl daemon-reload
systemctl enable voicedeal

echo "준비 완료: https://$domain (첫 배포 전까지 /api는 응답하지 않는다)"
