// 딜러 카드를 한 장씩 공개하는 연출에 쓰는 계산. 승패·정산은 서버가 정한다.
import type { Card } from '../../shared/api/client';
import type { RoundView } from './api';

/** 딜러가 카드를 한 장 공개하는 간격(바카라 카드 공개와 같다). */
export const DEALER_DRAW_MS = 1300;
/** 딜러가 마지막 카드를 받은 뒤 결과를 보여 주기까지 기다리는 시간. 사용자가 카드를 먼저 확인하게 한다. */
export const RESULT_DELAY_MS = 1200;

const VALUES: Record<string, number> = {
  ACE: 1, TWO: 2, THREE: 3, FOUR: 4, FIVE: 5, SIX: 6, SEVEN: 7, EIGHT: 8, NINE: 9, TEN: 10, JACK: 10, QUEEN: 10, KING: 10,
};

/** 블랙잭 점수. A 하나는 21을 넘지 않으면 11로 센다. 공개 중인 딜러 카드만 셀 때 쓴다. */
export function cardsTotal(cards: Card[]) {
  const hard = cards.reduce((sum, card) => sum + (VALUES[card.rank] ?? 0), 0);
  return cards.some((card) => card.rank === 'ACE') && hard + 10 <= 21 ? hard + 10 : hard;
}

/**
 * 새 상태를 받았을 때 곧바로 보여 줄 딜러 카드 수. 나머지는 한 장씩 공개한다.
 * 같은 판이면 전에 보이던 카드부터, 새 판이면 업카드 한 장부터 시작한다.
 */
export function dealerShownFrom(previous: RoundView | null, next: RoundView) {
  const before = previous && previous.roundId === next.roundId ? previous.dealerCards.length : 1;
  return Math.min(before, next.dealerCards.length);
}
