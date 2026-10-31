import type { Card, RoundResult } from './api';

const SUITS: Record<string, string> = { SPADES: '♠', HEARTS: '♥', DIAMONDS: '♦', CLUBS: '♣' };
const RANKS: Record<string, string> = {
  ACE: 'A', TWO: '2', THREE: '3', FOUR: '4', FIVE: '5', SIX: '6', SEVEN: '7', EIGHT: '8', NINE: '9',
  TEN: '10', JACK: 'J', QUEEN: 'Q', KING: 'K',
};
const SUIT_NAMES: Record<string, string> = { SPADES: '스페이드', HEARTS: '하트', DIAMONDS: '다이아몬드', CLUBS: '클로버' };

export const cardFace = (card: Card) => ({
  rank: RANKS[card.rank] ?? '?', suit: SUITS[card.suit] ?? '?',
  red: card.suit === 'HEARTS' || card.suit === 'DIAMONDS',
  label: `${SUIT_NAMES[card.suit] ?? card.suit} ${RANKS[card.rank] ?? card.rank}`,
});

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
