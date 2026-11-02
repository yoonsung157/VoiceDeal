import { expect, it } from 'vitest';
import type { HandOutcome, RoundView } from './api';
import { view } from './fixtures';
import { resultTone } from './result';

const settled = (outcomes: HandOutcome[], totalStake: number, totalPayout: number): RoundView => ({
  ...view, phase: 'SETTLED', totalStake, totalPayout,
  hands: outcomes.map((outcome) => ({ ...view.hands[0], outcome })),
});

it('손 결과가 한쪽이면 그대로, 섞이면 칩 증감으로 승패를 정한다', () => {
  expect(resultTone(settled(['BLACKJACK'], 1000, 2500))).toBe('win');
  expect(resultTone(settled(['PUSH'], 1000, 1000))).toBe('push');
  expect(resultTone(settled(['WIN', 'LOSE'], 2000, 2000))).toBe('push');
  expect(resultTone(settled(['WIN', 'LOSE'], 3000, 2000))).toBe('lose');
  expect(resultTone(settled(['WIN', 'PUSH'], 2000, 3000))).toBe('win');
});

it('보험금으로 칩 증감이 0이어도 손이 졌으면 패배다', () => {
  expect(resultTone(settled(['LOSE'], 1500, 1500))).toBe('lose');
});
