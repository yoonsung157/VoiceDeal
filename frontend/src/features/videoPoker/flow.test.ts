import { expect, it } from 'vitest';
import type { RoundView } from './api';
import { flippedSlots, isNewer } from './flow';

const view = (over: Partial<RoundView>): RoundView => ({
  requestId: null, roundId: 7, roundNo: 3, version: 0, phase: 'DEALT', stake: 100, cards: [], hand: 'NOTHING',
  multiplier: 0, held: null, outcome: null, payout: null, balanceAfter: 9_900, ...over,
});

it('새 판은 다섯 장을 모두, 바꾸기는 남기지 않은 자리만 뒤집는다', () => {
  expect(flippedSlots(null, view({}))).toEqual([0, 1, 2, 3, 4]);
  expect(flippedSlots(view({ roundId: 6, phase: 'SETTLED' }), view({}))).toEqual([0, 1, 2, 3, 4]);
  expect(flippedSlots(view({}), view({ version: 1, phase: 'SETTLED', held: [0, 3] }))).toEqual([1, 2, 4]);
  expect(flippedSlots(view({}), view({ version: 1, phase: 'SETTLED', held: [0, 1, 2, 3, 4] }))).toEqual([]);
});

it('같은 판이면 버전이, 다른 판이면 판 번호가 커야 새 상태다', () => {
  expect(isNewer(null, view({}))).toBe(true);
  expect(isNewer(view({}), view({ version: 1 }))).toBe(true);
  expect(isNewer(view({ version: 1 }), view({}))).toBe(false);
  expect(isNewer(view({ roundNo: 4 }), view({ roundNo: 3, version: 5 }))).toBe(false);
});
