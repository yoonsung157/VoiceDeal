#!/usr/bin/env bash
# 업로드된 릴리스를 설치하고 재시작한 뒤 상태를 확인한다. 실패 시 직전 버전으로 되돌린다.
# 사용: sudo voicedeal-install-release <릴리스 폴더> | sudo voicedeal-install-release --rollback
set -euo pipefail

app=/opt/voicedeal
web=/srv/voicedeal

wait_healthy() {
	for _ in $(seq 1 60); do
		if curl -fsS http://127.0.0.1:8080/actuator/health 2>/dev/null | grep -q '"UP"'; then
			return 0
		fi
		sleep 2
	done
	return 1
}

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

if [[ ${1:-} == --rollback ]]; then
	rollback && echo "이전 버전으로 되돌렸습니다."
	exit
fi

release=${1:?릴리스 폴더를 인자로 주세요.}
[[ -f $release/voicedeal.jar && -f $release/web/index.html ]] || { echo "릴리스 파일이 없습니다: $release" >&2; exit 1; }

install -o root -g root -m 644 "$release/voicedeal.jar" "$app/voicedeal.jar.new"
rm -rf "$web/web.new"
cp -r "$release/web" "$web/web.new"
chmod -R a+rX "$web/web.new"

[[ -f $app/voicedeal.jar ]] && cp -f "$app/voicedeal.jar" "$app/voicedeal.jar.prev"
mv -f "$app/voicedeal.jar.new" "$app/voicedeal.jar"
rm -rf "$web/web.prev"
[[ -d $web/web ]] && mv "$web/web" "$web/web.prev"
mv "$web/web.new" "$web/web"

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
exit 1
