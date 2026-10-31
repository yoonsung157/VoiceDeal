import type { RoundResult } from './api';

export interface RevealStep { side: 'player' | 'banker'; index: number }

/** 실제 배분 순서대로 공개한다: 플레이어 → 뱅커 → 플레이어 → 뱅커 → (플레이어 셋째) → (뱅커 셋째). */
export function revealOrder(result: RoundResult): RevealStep[] {
  const steps: RevealStep[] = [
    { side: 'player', index: 0 }, { side: 'banker', index: 0 }, { side: 'player', index: 1 }, { side: 'banker', index: 1 },
  ];
  if (result.playerCards.length > 2) steps.push({ side: 'player', index: 2 });
  if (result.bankerCards.length > 2) steps.push({ side: 'banker', index: 2 });
  return steps;
}
