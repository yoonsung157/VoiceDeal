import { expect, it } from 'vitest';
import { backupNotice, isBackupStatus } from './backup';

const status = { state: 'OK', lastAttemptAt: '2026-11-03T18:00:05Z', lastSuccessAt: '2026-11-03T18:00:05Z', file: 'voicedeal-x.dump.enc' } as const;

it('서버가 준 백업 상태 형식을 검사한다', () => {
  expect(isBackupStatus(status)).toBe(true);
  expect(isBackupStatus({ ...status, lastSuccessAt: null, file: null })).toBe(true);
  expect(isBackupStatus({ ...status, state: 'BROKEN' })).toBe(false);
  expect(isBackupStatus({ ...status, file: 3 })).toBe(false);
});

it('실패·오래됨·꺼짐은 경고, 정상은 정상, 정보 없음은 흐리게 보여 준다', () => {
  expect(backupNotice(status).tone).toBe('ok');
  for (const state of ['FAILED', 'STALE', 'SKIPPED'] as const) expect(backupNotice({ ...status, state }).tone).toBe('warn');
  expect(backupNotice({ ...status, state: 'NONE' }).tone).toBe('muted');
  expect(backupNotice(undefined).tone).toBe('muted');
  expect(backupNotice({ ...status, state: 'STALE' }).title).toMatch('하루');
});
