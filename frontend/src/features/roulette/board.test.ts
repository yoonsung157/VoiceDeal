import { expect, it } from 'vitest';
import { BOARD, OUTSIDE, WHEEL_ORDER, blockReason, color, covers, isSpot, multiplier, toBets, total } from './board';
import type { Spot } from './board';

it('유럽식 휠은 0~36을 한 번씩 담고 빨강은 18칸이다', () => {
  expect([...WHEEL_ORDER].sort((a, b) => a - b)).toEqual(Array.from({ length: 37 }, (_, i) => i));
  expect(Array.from({ length: 36 }, (_, i) => i + 1).filter((n) => color(n) === 'RED')).toHaveLength(18);
  expect([color(0), color(1), color(2), color(19), color(36)]).toEqual(['GREEN', 'RED', 'BLACK', 'RED', 'RED']);
});

it('판에는 모든 자리가 한 번씩 있다', () => {
  const spots = BOARD.map((cell) => cell.spot);
  expect(new Set(spots).size).toBe(49);
  expect(spots).toEqual(expect.arrayContaining([...OUTSIDE, '0', '36']));
  // 가로 판에서 3·6·…·36이 맨 윗줄, 세로 판에서 1·2·3이 첫 줄이다.
  expect(BOARD.find((c) => c.spot === '36')?.h).toEqual(['13', '1']);
  expect(BOARD.find((c) => c.spot === '1')?.v).toEqual(['1', '2']);
  expect(BOARD.find((c) => c.spot === '3')?.v).toEqual(['3', '2']);
});

it('자리마다 37칸 중 맞는 칸 수 × 배당이 36이라 환수율이 같다', () => {
  for (const { spot } of BOARD) {
    const hits = Array.from({ length: 37 }, (_, n) => n).filter((n) => covers(spot, n)).length;
    expect(hits * multiplier(spot)).toBe(36);
  }
  expect(covers('RED', 0)).toBe(false);
  expect(covers('0', 0)).toBe(true);
  expect(covers('COLUMN_2', 23)).toBe(true);
});

it('자리 이름 검사', () => {
  expect(['0', '7', '36', 'RED', 'COLUMN_3'].every(isSpot)).toBe(true);
  expect(['37', '07', '-1', '', 'GREEN', 7].some(isSpot)).toBe(false);
});

it('합계 100칩 이상(최대 없음), 100 단위, 잔액 안에서만 돌린다', () => {
  const layout = { RED: 500, '17': 100 };
  expect(total(layout)).toBe(600);
  expect(toBets({ ...layout, BLACK: 0 })).toEqual([{ spot: '17' as Spot, amount: 100 }, { spot: 'RED' as Spot, amount: 500 }]);
  expect(blockReason(layout, 600)).toBeNull();
  expect(blockReason({}, 600)).toContain('칩을 올려');
  expect(blockReason({ RED: 10_000, BLACK: 100 }, 50_000)).toBeNull();
  expect(blockReason({ RED: 150 }, 50_000)).toContain('100칩 단위');
  expect(blockReason(layout, 500)).toContain('잔액');
});
