import type { Card } from './api/client';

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

export const formatChips = (n: number) => n.toLocaleString('ko-KR');
