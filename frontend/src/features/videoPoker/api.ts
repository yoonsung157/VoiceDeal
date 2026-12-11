// 비디오 포커 API 클라이언트(docs/개발가이드.md "개발용 게임 API"). 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isCard, isNumber, isObject, json } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';
import { HAND_KEYS } from './hands';
import type { HandKey } from './hands';

export type Phase = 'DEALT' | 'SETTLED';
export type Outcome = 'WIN' | 'PUSH' | 'LOSE';
/**
 * 서버가 공개하는 판 상태. 남은 덱은 없다. hand는 지금 5장의 족보이고, held·outcome·payout은 정산 뒤에만 있다.
 * 상태 조회로 받은 판은 requestId가 null이다.
 */
export interface RoundView {
  requestId: string | null; roundId: number; roundNo: number; version: number; phase: Phase; stake: number;
  cards: Card[]; hand: HandKey; multiplier: number; held: number[] | null; outcome: Outcome | null;
  payout: number | null; balanceAfter: number;
}
export interface TableState { balance: number; lastRoundNo: number; round: RoundView | null }
export interface DealRequest { requestId: string; stake: number; expectedRoundNo: number }
export interface DrawRequest { requestId: string; held: number[]; expectedVersion: number }

const OUTCOMES = ['WIN', 'PUSH', 'LOSE'];
const isNullableNumber = (v: unknown) => v === null || isNumber(v);

export function isRoundView(v: unknown): v is RoundView {
  return isObject(v) && (v.requestId === null || typeof v.requestId === 'string') && isNumber(v.roundId)
    && isNumber(v.roundNo) && isNumber(v.version) && (v.phase === 'DEALT' || v.phase === 'SETTLED') && isNumber(v.stake)
    && Array.isArray(v.cards) && v.cards.length === 5 && v.cards.every(isCard)
    && HAND_KEYS.includes(v.hand as HandKey) && isNumber(v.multiplier)
    && (v.held === null || (Array.isArray(v.held) && v.held.every((i) => isNumber(i) && i >= 0 && i < 5)))
    && (v.outcome === null || OUTCOMES.includes(v.outcome as string)) && isNullableNumber(v.payout) && isNumber(v.balanceAfter);
}

const isTableState = (v: unknown): v is TableState => isObject(v) && isNumber(v.balance) && isNumber(v.lastRoundNo)
  && (v.round === null || isRoundView(v.round));

export const getState = (signal?: AbortSignal) => call('/api/video-poker/state', { signal }, isTableState);

export const dealRound = (request: DealRequest, signal?: AbortSignal) =>
  call('/api/video-poker/rounds', json('POST', request, signal), isRoundView);

export const drawCards = (roundId: number, request: DrawRequest, signal?: AbortSignal) =>
  call(`/api/video-poker/rounds/${roundId}/draw`, json('POST', request, signal), isRoundView);
