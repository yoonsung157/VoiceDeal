import { expect, it } from 'vitest';
import { EMPTY_BET, addStake, blockReason, clearStake, removeStake, selectTarget } from './betting';

it('금액은 최대 베팅 10,000칩을 넘지 않는다', () => {
  let bet = selectTarget(EMPTY_BET, 'PLAYER');
  bet = addStake(bet, 5000, 50_000);
  bet = addStake(bet, 5000, 50_000);
  bet = addStake(bet, 1000, 50_000);
  expect(bet.stake).toBe(10_000);
});
it('금액은 잔액을 100칩 단위로 내린 값을 넘지 않는다', () => {
  expect(addStake(EMPTY_BET, 5000, 1_250).stake).toBe(1_200);
  expect(addStake(EMPTY_BET, 100, 99).stake).toBe(0);
});
it('대상·최소 금액·잔액을 차례로 검사한다', () => {
  expect(blockReason(EMPTY_BET, 10_000)).toContain('골라');
  expect(blockReason(selectTarget(EMPTY_BET, 'TIE'), 10_000)).toContain('100칩 이상');
  expect(blockReason({ target: 'BANKER', stake: 150 }, 10_000)).toContain('100칩 단위');
  expect(blockReason({ target: 'BANKER', stake: 500 }, 400)).toContain('잔액');
  expect(blockReason({ target: 'BANKER', stake: 500 }, 500)).toBeNull();
});
it('금액을 빼되 0칩 아래로 내려가지 않는다', () => {
  expect(removeStake({ target: 'TIE', stake: 1_500 }, 500)).toEqual({ target: 'TIE', stake: 1_000 });
  expect(removeStake({ target: 'TIE', stake: 100 }, 500).stake).toBe(0);
});
it('초기화는 대상은 두고 금액만 지운다', () => {
  expect(clearStake({ target: 'PLAYER', stake: 3000 })).toEqual({ target: 'PLAYER', stake: 0 });
});
