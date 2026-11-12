#!/usr/bin/env bash
# 백업이 실제로 복원되는지 시험한다(2026-11-11 점검 ⑩: 복원은 README의 손 절차뿐이라 진짜 사고 때 처음 해 보게 됐다).
# 가장 최근 서버 덤프(또는 --drive면 Drive의 가장 최근 암호화 사본을 내려받아 비밀문구로 푼 것)를 임시 DB에 넣고
# 회원·거래 수를 센 뒤 임시 DB를 지운다. 운영 DB는 건드리지 않는다.
# 사용: sudo voicedeal-restore-test [--drive]
set -euo pipefail

dir=/var/backups/voicedeal
test_db=voicedeal_restore_test
work=$(mktemp -d)
cleanup() {
	rm -rf "$work"
	runuser -u postgres -- dropdb --if-exists "$test_db" 2>/dev/null || true
}
trap cleanup EXIT

if [[ ${1:-} == --drive ]]; then
	rclone_conf=/etc/voicedeal/rclone.conf
	pass_file=/etc/voicedeal/backup.pass
	remote=gdrive:voicedeal-backups
	[[ -s $rclone_conf && -s $pass_file ]] || { echo "Drive 연결 또는 비밀문구가 없습니다." >&2; exit 1; }
	latest=$(rclone --config "$rclone_conf" lsf --include 'voicedeal-*.dump.enc' "$remote" | sort | tail -n 1)
	[[ -n $latest ]] || { echo "Drive에 백업이 없습니다." >&2; exit 1; }
	rclone --config "$rclone_conf" copyto "$remote/$latest" "$work/backup.enc"
	openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:$pass_file" -in "$work/backup.enc" -out "$work/backup.dump"
	# 함께 올린 원본 해시가 있으면 풀어 낸 덤프와 맞춰 본다(바뀐 파일을 믿지 않게, 2026-11-11 점검 ⑳). 예전 백업에는 없다.
	sum_name="${latest%.enc}.sha256"
	if rclone --config "$rclone_conf" copyto "$remote/$sum_name" "$work/backup.sha256" 2>/dev/null; then
		expected=$(tr -d '[:space:]' < "$work/backup.sha256")
		actual=$(sha256sum "$work/backup.dump" | cut -d' ' -f1)
		[[ $expected == "$actual" ]] || { echo "해시가 맞지 않습니다: Drive 사본이 바뀌었거나 깨졌습니다 ($latest)" >&2; exit 1; }
		echo "해시 확인: 원본과 같음"
	else
		echo "해시 파일이 없는 예전 백업이라 해시 확인은 건너뜀"
	fi
	source="Drive $latest"
else
	latest=$(ls -1t "$dir"/voicedeal-*.dump 2>/dev/null | head -n 1 || true)
	[[ -n $latest ]] || { echo "서버에 백업이 없습니다: $dir" >&2; exit 1; }
	cp "$latest" "$work/backup.dump"
	source="$latest"
fi
chmod 644 "$work/backup.dump"
chmod 755 "$work"

runuser -u postgres -- dropdb --if-exists "$test_db"
runuser -u postgres -- createdb "$test_db"
runuser -u postgres -- pg_restore --no-owner --no-privileges --exit-on-error -d "$test_db" "$work/backup.dump"
counts=$(runuser -u postgres -- psql -X -At -d "$test_db" -c \
	"SELECT (SELECT count(*) FROM users) || ' users, ' || (SELECT count(*) FROM chip_transactions) || ' chip transactions'")
echo "복원 시험 성공: $source → $counts"
