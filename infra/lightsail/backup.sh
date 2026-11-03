#!/usr/bin/env bash
# PostgreSQL 덤프를 서버에 7일치 보관하고, 암호화한 사본을 Google Drive에 30일치 올린다(2026-11-03 사용자 결정).
# Drive 연결(/etc/voicedeal/rclone.conf)과 비밀문구(/etc/voicedeal/backup.pass)가 없으면 서버 보관만 한다.
# 올리기가 실패해도 서버 보관은 남기고, 실패를 기록한 뒤 0이 아닌 값으로 끝내 로그에서 보이게 한다.
set -euo pipefail

dir=/var/backups/voicedeal
name="voicedeal-$(date -u +%Y%m%dT%H%M%SZ).dump"
file="$dir/$name"
umask 077
runuser -u postgres -- pg_dump -Fc voicedeal > "$file.tmp"
mv "$file.tmp" "$file"
find "$dir" -name 'voicedeal-*.dump' -mtime +7 -delete
echo "백업 완료: $file"

rclone_conf=/etc/voicedeal/rclone.conf
pass_file=/etc/voicedeal/backup.pass
remote=gdrive:voicedeal-backups
if [[ ! -s $rclone_conf || ! -s $pass_file ]]; then
	echo "Drive 연결 또는 비밀문구가 없어 서버 밖 보관은 건너뜀"
	exit 0
fi

# 복원: openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass file:<비밀문구 파일> -in <파일>.enc -out <파일>.dump
encrypted=$(mktemp)
trap 'rm -f "$encrypted"' EXIT
openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass "file:$pass_file" -in "$file" -out "$encrypted"
if rclone --config "$rclone_conf" copyto "$encrypted" "$remote/$name.enc" \
	&& rclone --config "$rclone_conf" delete --min-age 30d --include 'voicedeal-*.dump.enc' "$remote"; then
	echo "Drive 보관 완료: $remote/$name.enc"
else
	echo "Drive 보관 실패: $remote/$name.enc (서버 보관은 남음)" >&2
	exit 1
fi
