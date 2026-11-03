import { expect, it } from 'vitest';
import { isRanking } from './api';

it('랭킹 응답 모양을 검사한다', () => {
  expect(isRanking({ items: [{ rank: 1, nickname: '일등', balance: 50000 }] })).toBe(true);
  expect(isRanking({ items: [] })).toBe(true);
  expect(isRanking({ items: [{ rank: 1, nickname: '일등' }] })).toBe(false);
  expect(isRanking({})).toBe(false);
});
