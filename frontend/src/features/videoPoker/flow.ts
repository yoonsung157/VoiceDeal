import type { RoundView } from './api';

// 판돈 한도는 블랙잭과 같다(서버 VideoPokerRules, 최대 금액은 없다(잔액까지, 2026-11-03 사용자 결정 "싹다 배팅제한 없애고").) 최종 검증은 서버가 한다.
export { MIN_STAKE, STAKE_UNIT, addStake, stakeBlock } from '../blackjack/flow';
export { sendSame } from '../../shared/api/retry';
export type { SendDeps } from '../../shared/api/retry';

/** 카드 한 장을 뒤집는 간격(ms). 받을 때 5장, 바꿀 때는 바꾼 장만 차례로 뒤집는다. */
export const FLIP_MS = 180;
/** 마지막 카드를 뒤집은 뒤 결과·잔액을 보여 주기까지 기다리는 시간(ms). */
export const RESULT_DELAY_MS = 350;

/**
 * next가 지금 보여 주는 판보다 새 상태인지. 판 번호가 크거나, 같은 판이면 버전이 커야 한다.
 * 늦게 도착한 응답이나 같은 요청의 재전송 결과가 이미 진행된 화면을 되돌리지 않게 한다.
 */
export function isNewer(current: RoundView | null, next: RoundView): boolean {
  if (!current) return true;
  if (next.roundNo !== current.roundNo) return next.roundNo > current.roundNo;
  return next.version > current.version;
}

/** previous에서 next로 바뀌며 새로 뒤집을 자리. 새 판이면 5장 모두, 같은 판의 바꾸기면 남기지 않은 자리다. */
export function flippedSlots(previous: RoundView | null, next: RoundView): number[] {
  if (!previous || previous.roundId !== next.roundId) return [0, 1, 2, 3, 4];
  if (next.phase === 'SETTLED' && previous.phase === 'DEALT') return [0, 1, 2, 3, 4].filter((i) => !next.held?.includes(i));
  return [];
}
