import { expect, it } from 'vitest';
import { databaseNotice, isDatabaseStatus } from './database';

const MB = 1024 ** 2;
const status = {
  totalBytes: 48 * MB,
  tables: [{ name: 'action_requests', totalBytes: 20 * MB, rows: 12345 }, { name: 'chat_messages', totalBytes: 136 * 1024, rows: 80 }],
  cleanup: [{ label: '하루 지난 채팅', at: '2026-11-03T23:30:00Z', count: 2 }, { label: '7일 지난 요청 응답', at: '2026-11-03T23:31:00Z', count: 0 }],
};
const NOW = Date.parse('2026-11-04T00:00:00Z');
const time = (value: string) => `@${value}`;

it('서버가 준 DB 상태 형식을 검사한다', () => {
  expect(isDatabaseStatus(status)).toBe(true);
  expect(isDatabaseStatus({ ...status, cleanup: [] })).toBe(true);
  expect(isDatabaseStatus({ ...status, tables: [{ name: 'x', totalBytes: '1', rows: 0 }] })).toBe(false);
  expect(isDatabaseStatus({ ...status, cleanup: undefined })).toBe(false);
});

it('DB 크기를 제목에, 큰 표는 크기·대략 줄 수로, 정리는 지운 개수·시각으로 보여 준다', () => {
  const notice = databaseNotice(status, time, NOW);
  expect(notice.tone).toBe('ok');
  expect(notice.title).toBe('DB 크기 48MB');
  expect(notice.tables.map((row) => row.value)).toEqual(['20MB · 약 12,345줄', '136KB · 약 80줄']);
  expect(notice.cleanup.map((row) => `${row.label}=${row.value}`)).toEqual(['하루 지난 채팅=2개 · @2026-11-03T23:30:00Z', '7일 지난 요청 응답=0개 · @2026-11-03T23:31:00Z']);
});

it('정리 작업이 두 시간 넘게 안 돌았으면 경고하고, 정보가 없으면 흐리게 보여 준다', () => {
  const late = databaseNotice({ ...status, cleanup: [{ ...status.cleanup[0], at: '2026-11-03T21:00:00Z' }] }, time, NOW);
  expect(late.tone).toBe('warn');
  expect(late.cleanup[0].warn).toBe(true);
  expect(databaseNotice({ ...status, cleanup: [] }, time, NOW).cleanup).toEqual([]);
  expect(databaseNotice(undefined, time).tone).toBe('muted');
});
