// 다이사이 API 클라이언트. 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isNumber, isObject, json, lookupRequest } from '../../shared/api/client';
import { SPOTS } from './spots';
import type { Spot } from './spots';

export interface BetResult { spot: Spot; stake: number; outcome: 'WIN' | 'LOSE'; payout: number }
export interface RollResult {
  requestId: string; roundId: number; roundNo: number;
  dice: number[]; total: number; triple: boolean;
  bets: BetResult[]; totalStake: number; totalPayout: number; balanceAfter: number;
}
export interface SicBoState { balance: number; lastRoundNo: number }
export interface RollRequest { requestId: string; bets: { spot: Spot; stake: number }[]; expectedRoundNo: number }

const isSpot = (v: unknown): v is Spot => SPOTS.includes(v as Spot);
const isDie = (v: unknown) => isNumber(v) && Number.isInteger(v) && v >= 1 && v <= 6;
const isBetResult = (v: unknown): v is BetResult => isObject(v) && isSpot(v.spot) && isNumber(v.stake)
  && (v.outcome === 'WIN' || v.outcome === 'LOSE') && isNumber(v.payout);

export function isRollResult(v: unknown): v is RollResult {
  return isObject(v) && typeof v.requestId === 'string' && isNumber(v.roundId) && isNumber(v.roundNo)
    && Array.isArray(v.dice) && v.dice.length === 3 && v.dice.every(isDie) && isNumber(v.total) && typeof v.triple === 'boolean'
    && Array.isArray(v.bets) && v.bets.length > 0 && v.bets.every(isBetResult)
    && isNumber(v.totalStake) && isNumber(v.totalPayout) && isNumber(v.balanceAfter);
}

export const getState = (signal?: AbortSignal) => call('/api/sic-bo/state', { signal },
  (b): b is SicBoState => isObject(b) && isNumber(b.balance) && isNumber(b.lastRoundNo));

export const roll = (request: RollRequest, signal?: AbortSignal) =>
  call('/api/sic-bo/rolls', json('POST', request, signal), isRollResult);

/** 처리된 요청의 저장된 결과. 아직 처리되지 않았으면 null. */
export const lookupRoll = (requestId: string) => lookupRequest(requestId, isRollResult);
