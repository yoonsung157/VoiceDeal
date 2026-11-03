import type { Card } from '../../shared/api/client';
import type { BaccaratRound } from './api';

export interface RevealStep { side: 'player' | 'banker'; index: number }

/** 실제 배분 순서대로 공개한다: 플레이어 → 뱅커 → 플레이어 → 뱅커 → (플레이어 셋째) → (뱅커 셋째). */
export function revealOrder(result: Pick<BaccaratRound, 'playerCards' | 'bankerCards'>): RevealStep[] {
  const steps: RevealStep[] = [
    { side: 'player', index: 0 }, { side: 'banker', index: 0 }, { side: 'player', index: 1 }, { side: 'banker', index: 1 },
  ];
  if (result.playerCards.length > 2) steps.push({ side: 'player', index: 2 });
  if (result.bankerCards.length > 2) steps.push({ side: 'banker', index: 2 });
  return steps;
}

const POINTS: Record<string, number> = {
  ACE: 1, TWO: 2, THREE: 3, FOUR: 4, FIVE: 5, SIX: 6, SEVEN: 7, EIGHT: 8, NINE: 9, TEN: 0, JACK: 0, QUEEN: 0, KING: 0,
};

/** 지금까지 공개된 카드의 바카라 점수(합의 끝자리). 공개된 카드가 없으면 null. */
export function shownScore(cards: Card[], side: RevealStep['side'], shown: Set<string>): number | null {
  const open = cards.filter((_, i) => shown.has(`${side}-${i}`));
  return open.length ? open.reduce((sum, c) => sum + (POINTS[c.rank] ?? 0), 0) % 10 : null;
}
