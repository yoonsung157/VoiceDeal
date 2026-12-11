#!/usr/bin/env bash
# 업로드된 릴리스를 설치하고 재시작한 뒤 상태를 확인한다. 실패 시 직전 버전으로 되돌린다.
# 사용: sudo voicedeal-install-release <릴리스 폴더> | sudo voicedeal-install-release --rollback
set -euo pipefail

app=/opt/voicedeal
# Caddy가 /srv/voicedeal/web을 내보낸다. 새 화면은 그 옆 web.new에 풀고 web과 바꾼다(2026-11-11 "/srv/voicedeal/web"으로 잘못 바꿔 화면이 web/web에 들어가던 것을 되돌림).
web=/srv/voicedeal
backups=/var/backups/voicedeal
predeploy=""

wait_healthy() {
	for _ in $(seq 1 60); do
		if curl -fsS http://127.0.0.1:8080/actuator/health 2>/dev/null | grep -q '"UP"'; then
			return 0
		fi
		sleep 2
	done
	return 1
}

# 앱 파일만 직전 버전으로 되돌린다. DB는 되돌리지 않는다(되돌리면 그 사이 쌓인 기록을 잃음).
rollback() {
	[[ -f $app/voicedeal.jar.prev ]] || { echo "되돌릴 이전 버전이 없습니다." >&2; return 1; }
	mv -f "$app/voicedeal.jar.prev" "$app/voicedeal.jar"
	if [[ -d $web/web.prev ]]; then
		rm -rf "$web/web"
		mv "$web/web.prev" "$web/web"
	fi
	systemctl restart voicedeal
	wait_healthy
}

# 새 버전이 DB 마이그레이션을 적용한 뒤 되돌리면 옛 앱이 새 DB 구조로 돈다. 그때 쓸 수 있게 덤프 위치를 알린다(2026-11-11 점검 ⑩).
rollback_note() {
	local last=${predeploy:-$(ls -1t "$backups"/predeploy-*.dump 2>/dev/null | head -n 1 || true)}
	echo "주의: 앱만 되돌렸고 DB는 그대로다. 새 버전에 DB 마이그레이션이 있었다면 옛 앱과 맞지 않을 수 있다." >&2
	if [[ -n $last ]]; then
		echo "배포 직전 DB 덤프: $last (docs/개발가이드.md '복원' 절의 pg_restore로 되돌릴 수 있음, 그 뒤 기록은 사라짐)" >&2
	fi
}

if [[ ${1:-} == --rollback ]]; then
	rollback && echo "이전 버전으로 되돌렸습니다."
	rollback_note
	exit
fi

release=${1:?릴리스 폴더를 인자로 주세요.}
[[ -f $release/voicedeal.jar && -f $release/web/index.html ]] || { echo "릴리스 파일이 없습니다: $release" >&2; exit 1; }

# 배포 직전 DB를 서버 안에 덤프해 둔다(새 마이그레이션이 있어도 손으로 백업하는 것을 잊지 않게). 최근 3개만 남긴다.
# 덤프에 실패하면 배포하지 않는다.
install -d -o root -g root -m 700 "$backups"
predeploy="$backups/predeploy-$(date -u +%Y%m%dT%H%M%SZ).dump"
(umask 077 && runuser -u postgres -- pg_dump -Fc voicedeal > "$predeploy.tmp")
mv "$predeploy.tmp" "$predeploy"
ls -1t "$backups"/predeploy-*.dump 2>/dev/null | tail -n +4 | xargs -r rm -f
echo "배포 전 DB 덤프: $predeploy"

install -o root -g root -m 644 "$release/voicedeal.jar" "$app/voicedeal.jar.new"
rm -rf "$web/web.new"
cp -r "$release/web" "$web/web.new"
chmod -R a+rX "$web/web.new"

# 여기부터 파일을 바꾸는 중에 실패하면(디스크 부족 등) 반쯤 바뀐 채 남지 않게 직전 버전으로 되돌린다.
trap 'echo "설치 중 실패해 직전 버전으로 되돌립니다." >&2; rollback || true; rollback_note' ERR
[[ -f $app/voicedeal.jar ]] && cp -f "$app/voicedeal.jar" "$app/voicedeal.jar.prev"
mv -f "$app/voicedeal.jar.new" "$app/voicedeal.jar"
rm -rf "$web/web.prev"
if [[ -d $web/web ]]; then mv "$web/web" "$web/web.prev"; fi
mv "$web/web.new" "$web/web"
trap - ERR

systemctl restart voicedeal
if wait_healthy; then
	rm -rf "$release"
	echo "배포 완료: 백엔드 health UP"
	exit 0
fi

echo "새 버전이 health UP이 되지 않았습니다. 최근 로그:" >&2
journalctl -u voicedeal -n 80 --no-pager >&2 || true
if rollback; then
	echo "이전 버전으로 되돌렸습니다." >&2
fi
rollback_note
exit 1
