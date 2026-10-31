// 바카라 API 클라이언트. 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isCard, isNumber, isObject, json, lookupRequest } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';

export type Side = 'PLAYER' | 'BANKER' | 'TIE';
export type Outcome = 'WIN' | 'LOSE' | 'PUSH';
export interface RoundResult {
  requestId: string; roundId: number; roundNo: number; target: Side; stake: number;
  playerCards: Card[]; bankerCards: Card[]; playerScore: number; bankerScore: number;
  winner: Side; outcome: Outcome; payout: number; balanceAfter: number;
}
export interface TableState { balance: number; lastRoundNo: number }
export interface StartRequest { requestId: string; target: Side; stake: number; expectedRoundNo: number }

const SIDES = ['PLAYER', 'BANKER', 'TIE'];
const OUTCOMES = ['WIN', 'LOSE', 'PUSH'];
const isCards = (v: unknown) => Array.isArray(v) && v.length >= 2 && v.length <= 3 && v.every(isCard);

export function isRoundResult(v: unknown): v is RoundResult {
  return isObject(v) && typeof v.requestId === 'string' && isNumber(v.roundId) && isNumber(v.roundNo)
    && SIDES.includes(v.target as string) && isNumber(v.stake) && isCards(v.playerCards) && isCards(v.bankerCards)
    && isNumber(v.playerScore) && isNumber(v.bankerScore) && SIDES.includes(v.winner as string)
    && OUTCOMES.includes(v.outcome as string) && isNumber(v.payout) && isNumber(v.balanceAfter);
}

export const getState = (userId: number, signal?: AbortSignal) => call('/api/baccarat/state', { signal },
  (b): b is TableState => isObject(b) && isNumber(b.balance) && isNumber(b.lastRoundNo), userId);

export const startRound = (userId: number, request: StartRequest, signal?: AbortSignal) =>
  call('/api/baccarat/rounds', json('POST', request, signal), isRoundResult, userId);

/** 처리된 요청의 저장된 결과. 아직 처리되지 않았으면 null. */
export const lookupRound = (userId: number, requestId: string) => lookupRequest(userId, requestId, isRoundResult);
