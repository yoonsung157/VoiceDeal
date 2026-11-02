#!/usr/bin/env bash
# PostgreSQL 덤프를 7일치 보관한다. 같은 디스크에 있으므로 서버 장애 대비로는 부족하다.
set -euo pipefail

dir=/var/backups/voicedeal
file="$dir/voicedeal-$(date -u +%Y%m%dT%H%M%SZ).dump"
umask 077
runuser -u postgres -- pg_dump -Fc voicedeal > "$file.tmp"
mv "$file.tmp" "$file"
find "$dir" -name 'voicedeal-*.dump' -mtime +7 -delete
echo "백업 완료: $file"
