// 드래곤 타이거 API 클라이언트. 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isCard, isNumber, isObject, json, lookupRequest } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';
import { SPOTS } from './spots';
import type { Spot, Winner } from './spots';

/** HALF는 타이에서 드래곤·타이거 베팅의 절반을 돌려받은 경우다. */
export interface BetResult { spot: Spot; stake: number; outcome: 'WIN' | 'LOSE' | 'HALF'; payout: number }
export interface DealResult {
  requestId: string; roundId: number; roundNo: number;
  dragonCard: Card; tigerCard: Card; dragonRank: number; tigerRank: number; winner: Winner; suitedTie: boolean;
  bets: BetResult[]; totalStake: number; totalPayout: number; balanceAfter: number;
}
export interface DragonTigerState { balance: number; lastRoundNo: number }
export interface DealRequest { requestId: string; bets: { spot: Spot; stake: number }[]; expectedRoundNo: number }

const isSpot = (v: unknown): v is Spot => SPOTS.includes(v as Spot);
const isRank = (v: unknown) => isNumber(v) && Number.isInteger(v) && v >= 1 && v <= 13;
const isBetResult = (v: unknown): v is BetResult => isObject(v) && isSpot(v.spot) && isNumber(v.stake)
  && (v.outcome === 'WIN' || v.outcome === 'LOSE' || v.outcome === 'HALF') && isNumber(v.payout);

export function isDealResult(v: unknown): v is DealResult {
  return isObject(v) && typeof v.requestId === 'string' && isNumber(v.roundId) && isNumber(v.roundNo)
    && isCard(v.dragonCard) && isCard(v.tigerCard) && isRank(v.dragonRank) && isRank(v.tigerRank)
    && (v.winner === 'DRAGON' || v.winner === 'TIGER' || v.winner === 'TIE') && typeof v.suitedTie === 'boolean'
    && Array.isArray(v.bets) && v.bets.length > 0 && v.bets.every(isBetResult)
    && isNumber(v.totalStake) && isNumber(v.totalPayout) && isNumber(v.balanceAfter);
}

export const getState = (signal?: AbortSignal) => call('/api/dragon-tiger/state', { signal },
  (b): b is DragonTigerState => isObject(b) && isNumber(b.balance) && isNumber(b.lastRoundNo));

export const deal = (request: DealRequest, signal?: AbortSignal) =>
  call('/api/dragon-tiger/rounds', json('POST', request, signal), isDealResult);

/** 처리된 요청의 저장된 결과. 아직 처리되지 않았으면 null. */
export const lookupDeal = (requestId: string) => lookupRequest(requestId, isDealResult);
