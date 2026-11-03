// 규칙은 서버(UltimateHoldemRules)가 정한다. 여기 값은 화면 표시와 요청 전 안내용이다(PROJECT.md "얼티밋 홀덤 규칙").
import type { RoundView } from './api';

export const MIN_ANTE = 100;
export const MAX_ANTE = 1500;
export const MAX_TRIPS = 1000;
export const STAKE_UNIT = 100;

export const ACTIONS = ['PLAY_4X', 'PLAY_3X', 'PLAY_2X', 'PLAY_1X', 'CHECK', 'FOLD'] as const;
export type Action = typeof ACTIONS[number];
export const ACTION_LABELS: Record<Action, string> = {
  PLAY_4X: '4배 플레이', PLAY_3X: '3배 플레이', PLAY_2X: '2배 플레이', PLAY_1X: '1배 플레이', CHECK: '체크', FOLD: '폴드',
};
export const ACTION_MULTIPLE: Record<Action, number> = { PLAY_4X: 4, PLAY_3X: 3, PLAY_2X: 2, PLAY_1X: 1, CHECK: 0, FOLD: 0 };

export const CATEGORIES = ['HIGH_CARD', 'ONE_PAIR', 'TWO_PAIR', 'THREE_OF_A_KIND', 'STRAIGHT', 'FLUSH', 'FULL_HOUSE',
  'FOUR_OF_A_KIND', 'STRAIGHT_FLUSH', 'ROYAL_FLUSH'] as const;
export type Category = typeof CATEGORIES[number];
export const CATEGORY_LABELS: Record<Category, string> = {
  HIGH_CARD: '하이카드', ONE_PAIR: '원페어', TWO_PAIR: '투페어', THREE_OF_A_KIND: '트리플', STRAIGHT: '스트레이트',
  FLUSH: '플러시', FULL_HOUSE: '풀하우스', FOUR_OF_A_KIND: '포카드', STRAIGHT_FLUSH: '스트레이트 플러시', ROYAL_FLUSH: '로열 플러시',
};

/** 블라인드·트립스 배당(원금 제외). 도움말과 판 옆 배당표에 쓴다. */
export const BLIND_PAYS: [Category, string][] = [['ROYAL_FLUSH', '500:1'], ['STRAIGHT_FLUSH', '50:1'], ['FOUR_OF_A_KIND', '10:1'],
  ['FULL_HOUSE', '3:1'], ['FLUSH', '3:2'], ['STRAIGHT', '1:1']];
export const TRIPS_PAYS: [Category, string][] = [['ROYAL_FLUSH', '50:1'], ['STRAIGHT_FLUSH', '40:1'], ['FOUR_OF_A_KIND', '30:1'],
  ['FULL_HOUSE', '8:1'], ['FLUSH', '7:1'], ['STRAIGHT', '4:1'], ['THREE_OF_A_KIND', '3:1']];

/** 카드를 받을 수 없는 이유. 받을 수 있으면 null. 리버 1배 플레이까지 낼 수 있어야 한다(앤티 × 3 + 트립스). */
export function dealBlock(ante: number, trips: number, balance: number): string | null {
  if (ante < MIN_ANTE) return '앤티를 올려 주세요. 블라인드는 앤티와 같은 금액이 함께 걸려요.';
  if (ante > MAX_ANTE || ante % STAKE_UNIT !== 0) return '앤티는 100~1,500칩, 100칩 단위예요.';
  if (trips > MAX_TRIPS || trips % STAKE_UNIT !== 0) return '트립스는 0~1,000칩, 100칩 단위예요.';
  if (ante * 3 + trips > balance) return '잔액이 부족해요. 앤티의 3배와 트립스 금액이 필요해요.';
  return null;
}

/** 한도 안에서 칩을 더한다. 더할 수 없으면 그대로. */
export const addTo = (current: number, amount: number, max: number) => Math.min(max, current + amount);

/**
 * next가 지금 보여 주는 판보다 새 상태인지. 판 번호가 크거나, 같은 판이면 버전이 커야 한다.
 * 늦게 도착한 응답이나 같은 요청의 재전송 결과가 이미 진행된 화면을 되돌리지 않게 한다.
 */
export function isNewer(current: RoundView | null, next: RoundView): boolean {
  if (!current) return true;
  if (next.roundNo !== current.roundNo) return next.roundNo > current.roundNo;
  return next.version > current.version;
}

/** 새로 뒤집을 카드 키(`board-0`, `dealer-1`…). 같은 판에서 새로 열린 보드와, 정산 때 딜러 카드다. */
export function newlyShown(previous: RoundView | null, next: RoundView): string[] {
  const sameRound = previous?.roundId === next.roundId;
  const keys: string[] = [];
  if (!sameRound) keys.push('player-0', 'player-1');
  const from = sameRound ? previous!.board.length : 0;
  for (let i = from; i < next.board.length; i++) keys.push(`board-${i}`);
  if (next.dealerCards.length && !(sameRound && previous!.dealerCards.length)) keys.push('dealer-0', 'dealer-1');
  return keys;
}
