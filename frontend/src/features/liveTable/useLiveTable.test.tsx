// @vitest-environment jsdom
import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

// 테스트가 응답 도착 순서를 정하는 가짜 getTable과, 알림을 직접 보내는 가짜 watchChanges.
const fake = vi.hoisted(() => ({
  pending: [] as Array<{ resolve: (v: unknown) => void }>,
  onChange: null as null | (() => void),
  // 실제 앱처럼 렌더마다 같은 함수여야 한다(바뀌면 훅이 다시 연결하며 진행 중 요청을 버린다).
  session: { signedOut: () => {} },
}));
vi.mock('./api', async (original) => ({
  ...(await original<typeof import('./api')>()),
  getTable: vi.fn(() => new Promise((resolve) => { fake.pending.push({ resolve }); })),
}));
vi.mock('../sevenPoker/socket', () => ({
  watchChanges: (options: { onChange: () => void }) => { fake.onChange = options.onChange; return () => {}; },
}));
vi.mock('../auth/session', () => ({ useSession: () => fake.session }));
vi.mock('../../shared/sound/engine', () => ({ playSound: vi.fn() }));
import { useLiveTable } from './useLiveTable';

const view = (roundId: number) => ({
  game: 'BACCARAT', phase: 'BETTING', roundId, roundNo: roundId, phaseEndsAt: null, settledAt: null,
  serverNow: new Date().toISOString(), bettingSeconds: 15, watchers: 1, totals: [], myBets: [], result: null, history: [],
});

beforeEach(() => { fake.pending = []; fake.onChange = null; });
afterEach(cleanup);

it('먼저 보낸 다시 읽기의 응답이 늦게 와도 나중 응답이 만든 새 상태를 덮지 않는다', async () => {
  // 2026-11-11 점검 ⑨: 알림·시계·베팅 뒤 읽기가 겹칠 때 늦게 도착한 옛 응답이 화면을 되돌리던 문제.
  const { result } = renderHook(() => useLiveTable('baccarat', (r: unknown): r is unknown => true));
  await act(async () => { fake.onChange?.(); fake.onChange?.(); });
  expect(fake.pending.length).toBeGreaterThanOrEqual(2);
  const older = fake.pending[0];
  const newer = fake.pending[fake.pending.length - 1];

  await act(async () => { newer.resolve(view(2)); });
  expect(result.current.view?.roundId).toBe(2);
  await act(async () => { older.resolve(view(1)); });
  expect(result.current.view?.roundId).toBe(2);
});

it('순서대로 도착한 응답은 모두 반영한다', async () => {
  const { result } = renderHook(() => useLiveTable('baccarat', (r: unknown): r is unknown => true));
  await act(async () => { fake.onChange?.(); fake.onChange?.(); });
  const [first, second] = [fake.pending[0], fake.pending[fake.pending.length - 1]];
  await act(async () => { first.resolve(view(1)); });
  expect(result.current.view?.roundId).toBe(1);
  await act(async () => { second.resolve(view(2)); });
  expect(result.current.view?.roundId).toBe(2);
});
