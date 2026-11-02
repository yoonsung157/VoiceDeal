// 룰렛 API 클라이언트. 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isNumber, isObject, json, lookupRequest } from '../../shared/api/client';
import { isSpot } from './board';
import type { Color, Spot } from './board';

export type Outcome = 'WIN' | 'LOSE' | 'PUSH';
export interface Bet { spot: Spot; amount: number }
export interface BetResult extends Bet { multiplier: number; won: boolean; payout: number }
export interface SpinResult {
  requestId: string; roundId: number; roundNo: number; number: number; color: Color;
  bets: BetResult[]; total: number; outcome: Outcome; payout: number; balanceAfter: number;
}
export interface RouletteState { balance: number; lastRoundNo: number }
export interface SpinRequest { requestId: string; bets: Bet[]; expectedRoundNo: number }

const isBetResult = (v: unknown): v is BetResult => isObject(v) && isSpot(v.spot) && isNumber(v.amount)
  && isNumber(v.multiplier) && typeof v.won === 'boolean' && isNumber(v.payout);

export function isSpinResult(v: unknown): v is SpinResult {
  return isObject(v) && typeof v.requestId === 'string' && isNumber(v.roundId) && isNumber(v.roundNo)
    && isNumber(v.number) && v.number >= 0 && v.number <= 36 && ['RED', 'BLACK', 'GREEN'].includes(v.color as string)
    && Array.isArray(v.bets) && v.bets.length > 0 && v.bets.every(isBetResult) && isNumber(v.total)
    && ['WIN', 'LOSE', 'PUSH'].includes(v.outcome as string) && isNumber(v.payout) && isNumber(v.balanceAfter);
}

export const getState = (signal?: AbortSignal) => call('/api/roulette/state', { signal },
  (b): b is RouletteState => isObject(b) && isNumber(b.balance) && isNumber(b.lastRoundNo));

export const spin = (request: SpinRequest, signal?: AbortSignal) =>
  call('/api/roulette/spins', json('POST', request, signal), isSpinResult);

/** 처리된 요청의 저장된 결과. 아직 처리되지 않았으면 null. */
export const lookupSpin = (requestId: string) => lookupRequest(requestId, isSpinResult);
