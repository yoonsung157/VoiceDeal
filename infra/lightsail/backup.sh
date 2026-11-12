#!/usr/bin/env bash
# PostgreSQL 덤프를 서버에 7일치 보관하고, 암호화한 사본을 Google Drive에 30일치 올린다(2026-11-03 사용자 결정).
# Drive 연결(/etc/voicedeal/rclone.conf)과 비밀문구(/etc/voicedeal/backup.pass)가 없으면 서버 보관만 한다.
# 올리기가 실패해도 서버 보관은 남기고, 실패를 기록한 뒤 0이 아닌 값으로 끝내 로그에서 보이게 한다.
# 서버 밖 보관 결과는 /var/lib/voicedeal/backup-status에 남겨 관리자 대시보드가 보여 준다(AdminBackupStatus).
set -euo pipefail

status_file=/var/lib/voicedeal/backup-status
# result는 OK·FAILED·SKIPPED. 마지막 성공 시각은 실패해도 그대로 둔다(대시보드가 하루 넘게 성공이 없으면 경고).
write_status() {
	local result=$1 remote_file=$2 now last_success
	now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
	last_success=$(sed -n 's/^last_success=//p' "$status_file" 2>/dev/null || true)
	[[ $result == OK ]] && last_success=$now
	install -d -m 755 "$(dirname "$status_file")"
	printf 'attempt=%s\nresult=%s\nfile=%s\nlast_success=%s\n' "$now" "$result" "$remote_file" "$last_success" > "$status_file.tmp"
	chmod 644 "$status_file.tmp"
	mv "$status_file.tmp" "$status_file"
}

dir=/var/backups/voicedeal
name="voicedeal-$(date -u +%Y%m%dT%H%M%SZ).dump"
file="$dir/$name"
umask 077
# 덤프 단계에서 멈추면(디스크 부족·DB 꺼짐 등) 예전에는 결과 파일을 남기지 않아 대시보드는 하루 뒤에야 알았다.
# 이제 어디서 멈춰도 바로 FAILED를 남긴다(2026-11-11 점검 ⑩).
trap 'write_status FAILED "$name"; rm -f "$file.tmp"' ERR
runuser -u postgres -- pg_dump -Fc voicedeal > "$file.tmp"
# 덤프가 비었거나 깨졌으면 목록을 읽지 못해 실패로 끝난다(빈 파일을 백업으로 믿지 않게).
pg_restore --list "$file.tmp" > /dev/null
mv "$file.tmp" "$file"
find "$dir" -name 'voicedeal-*.dump' -mtime +7 -delete
echo "백업 완료: $file"

rclone_conf=/etc/voicedeal/rclone.conf
pass_file=/etc/voicedeal/backup.pass
remote=gdrive:voicedeal-backups
if [[ ! -s $rclone_conf || ! -s $pass_file ]]; then
	echo "Drive 연결 또는 비밀문구가 없어 서버 밖 보관은 건너뜀"
	write_status SKIPPED ""
	exit 0
fi

# 복원: openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass file:<비밀문구 파일> -in <파일>.enc -out <파일>.dump
encrypted=$(mktemp)
checksum=$(mktemp)
trap 'rm -f "$encrypted" "$checksum"' EXIT
openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass "file:$pass_file" -in "$file" -out "$encrypted"
# 이 암호화(CBC)는 파일이 바뀌어도 알아채지 못한다. 원본 덤프의 SHA-256을 함께 올려 복원 시험(restore-test)이
# 풀어 낸 덤프와 맞춰 본다(2026-11-11 점검 ⑳). 해시는 덤프 내용을 드러내지 않는다.
sha256sum "$file" | cut -d' ' -f1 > "$checksum"
# 여기부터는 올리기 실패를 아래에서 직접 기록한다.
trap - ERR
if rclone --config "$rclone_conf" copyto "$encrypted" "$remote/$name.enc" \
	&& rclone --config "$rclone_conf" copyto "$checksum" "$remote/$name.sha256" \
	&& rclone --config "$rclone_conf" delete --min-age 30d --include 'voicedeal-*.dump.enc' --include 'voicedeal-*.dump.sha256' "$remote"; then
	echo "Drive 보관 완료: $remote/$name.enc"
	write_status OK "$name.enc"
else
	echo "Drive 보관 실패: $remote/$name.enc (서버 보관은 남음)" >&2
	write_status FAILED "$name.enc"
	exit 1
fi
