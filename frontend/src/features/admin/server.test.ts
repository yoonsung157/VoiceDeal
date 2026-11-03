import { expect, it } from 'vitest';
import { bytes, isServerStatus, serverNotice } from './server';

const GB = 1024 ** 3;
const status = {
  disk: { totalBytes: 40 * GB, freeBytes: 30 * GB, warn: false },
  memory: { totalBytes: 2 * GB, freeBytes: 0.8 * GB, warn: false },
  heap: { maxBytes: 512 * 1024 ** 2, usedBytes: 300 * 1024 ** 2, usedAfterGcBytes: 120 * 1024 ** 2, warn: false },
  errors: { last24h: 0, countingSince: '2026-11-01T00:00:00Z', warn: false },
};
const NOW = Date.parse('2026-11-03T00:00:00Z');

it('서버가 준 서버 상태 형식을 검사한다', () => {
  expect(isServerStatus(status)).toBe(true);
  expect(isServerStatus({ ...status, disk: null, memory: null })).toBe(true);
  expect(isServerStatus({ ...status, heap: { ...status.heap, warn: 'no' } })).toBe(false);
  expect(isServerStatus({ ...status, errors: undefined })).toBe(false);
});

it('정상이면 값과 함께 정상으로, 기준을 넘은 항목은 제목에 모아 경고한다', () => {
  const ok = serverNotice(status, NOW);
  expect(ok.tone).toBe('ok');
  expect(ok.rows.map((row) => row.value)).toEqual(['30.0GB / 40.0GB (75%)', '819MB / 2.0GB (40%)', '120MB / 512MB (23%) · 지금 300MB', '0건']);
  expect(ok.rows[3].label).toBe('오류 로그(최근 24시간)');
  const warn = serverNotice({ ...status, disk: { ...status.disk, warn: true }, errors: { ...status.errors, last24h: 7, warn: true } }, NOW);
  expect(warn.tone).toBe('warn');
  expect(warn.title).toBe('서버 확인 필요: 디스크 여유·오류 로그');
  expect(warn.rows.filter((row) => row.warn)).toHaveLength(2);
});

it('앱을 다시 시작한 지 하루가 안 되면 오류 수의 기간을 앱 시작 후로 적고, 정보가 없으면 흐리게 보여 준다', () => {
  expect(serverNotice({ ...status, errors: { ...status.errors, countingSince: '2026-11-02T20:00:00Z' } }, NOW).rows[3].label).toBe('오류 로그(앱 시작 후)');
  expect(serverNotice({ ...status, disk: null }, NOW).rows[0].value).toBe('읽지 못함');
  expect(serverNotice(undefined).tone).toBe('muted');
  expect(bytes(5 * 1024 ** 2)).toBe('5MB');
});
