// 얼티밋 홀덤 API 클라이언트(docs/개발가이드.md "개발용 게임 API"). 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isCard, isNumber, isObject, json } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';
import { ACTIONS, CATEGORIES } from './rules';
import type { Action, Category } from './rules';

export type Phase = 'PREFLOP' | 'FLOP' | 'RIVER' | 'SETTLED';
export type Spot = 'ANTE' | 'BLIND' | 'PLAY' | 'TRIPS';
export interface BetResult { spot: Spot; stake: number; outcome: 'WIN' | 'PUSH' | 'LOSE'; payout: number }
/**
 * 서버가 공개하는 판 상태. board는 지금까지 연 카드(0·3·5장), 딜러 카드와 결과는 정산 뒤에만 있다.
 * 상태 조회로 받은 판은 requestId가 null이다. winner는 1 플레이어 승, 0 무승부, -1 딜러 승.
 */
export interface RoundView {
  requestId: string | null; roundId: number; roundNo: number; version: number; phase: Phase;
  ante: number; trips: number; play: number; folded: boolean;
  playerCards: Card[]; board: Card[]; dealerCards: Card[];
  playerHand: Category | null; dealerHand: Category | null; dealerQualifies: boolean | null; winner: number | null;
  allowedActions: Action[]; bets: BetResult[] | null; totalStake: number; totalPayout: number | null; balanceAfter: number;
}
export interface TableState { balance: number; lastRoundNo: number; round: RoundView | null }
export interface DealRequest { requestId: string; ante: number; trips: number; expectedRoundNo: number }
export interface ActionRequest { requestId: string; action: Action; expectedVersion: number }

const PHASES = ['PREFLOP', 'FLOP', 'RIVER', 'SETTLED'];
const SPOTS = ['ANTE', 'BLIND', 'PLAY', 'TRIPS'];
const isCategory = (v: unknown) => v === null || CATEGORIES.includes(v as Category);
const isCards = (v: unknown, sizes: number[]) => Array.isArray(v) && sizes.includes(v.length) && v.every(isCard);
const isBet = (v: unknown): v is BetResult => isObject(v) && SPOTS.includes(v.spot as string) && isNumber(v.stake)
  && ['WIN', 'PUSH', 'LOSE'].includes(v.outcome as string) && isNumber(v.payout);

export function isRoundView(v: unknown): v is RoundView {
  return isObject(v) && (v.requestId === null || typeof v.requestId === 'string') && isNumber(v.roundId)
    && isNumber(v.roundNo) && isNumber(v.version) && PHASES.includes(v.phase as string)
    && isNumber(v.ante) && isNumber(v.trips) && isNumber(v.play) && typeof v.folded === 'boolean'
    && isCards(v.playerCards, [2]) && isCards(v.board, [0, 3, 5]) && isCards(v.dealerCards, [0, 2])
    && isCategory(v.playerHand) && isCategory(v.dealerHand)
    && (v.dealerQualifies === null || typeof v.dealerQualifies === 'boolean') && (v.winner === null || isNumber(v.winner))
    && Array.isArray(v.allowedActions) && v.allowedActions.every((a) => ACTIONS.includes(a as Action))
    && (v.bets === null || (Array.isArray(v.bets) && v.bets.every(isBet)))
    && isNumber(v.totalStake) && (v.totalPayout === null || isNumber(v.totalPayout)) && isNumber(v.balanceAfter);
}

const isTableState = (v: unknown): v is TableState => isObject(v) && isNumber(v.balance) && isNumber(v.lastRoundNo)
  && (v.round === null || isRoundView(v.round));

export const getState = (signal?: AbortSignal) => call('/api/ultimate-holdem/state', { signal }, isTableState);

export const dealRound = (request: DealRequest, signal?: AbortSignal) =>
  call('/api/ultimate-holdem/rounds', json('POST', request, signal), isRoundView);

export const act = (roundId: number, request: ActionRequest, signal?: AbortSignal) =>
  call(`/api/ultimate-holdem/rounds/${roundId}/actions`, json('POST', request, signal), isRoundView);
