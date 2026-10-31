// 블랙잭 API 클라이언트(README "개발용 게임 API"). 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isCard, isNumber, isObject, json } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';

export type Phase = 'INSURANCE' | 'PLAYER_TURN' | 'SETTLED';
export type Action = 'INSURE' | 'DECLINE_INSURANCE' | 'HIT' | 'STAND' | 'DOUBLE' | 'SPLIT';
export type HandOutcome = 'BLACKJACK' | 'WIN' | 'LOSE' | 'PUSH';
export interface Hand {
  cards: Card[]; stake: number; total: number; soft: boolean; blackjack: boolean; bust: boolean;
  doubled: boolean; done: boolean; outcome: HandOutcome | null; payout: number | null;
}
/** 서버가 공개하는 판 상태. 숨은 딜러 카드와 남은 카드는 없다. 상태 조회로 받은 판은 requestId가 null이다. */
export interface RoundView {
  requestId: string | null; roundId: number; roundNo: number; version: number; phase: Phase;
  baseStake: number; insuranceStake: number; hands: Hand[]; activeHand: number;
  dealerCards: Card[]; dealerTotal: number; holeHidden: boolean; allowedActions: Action[];
  totalStake: number | null; totalPayout: number | null; balanceAfter: number;
}
export interface TableState { balance: number; lastRoundNo: number; round: RoundView | null }
export interface StartRequest { requestId: string; stake: number; expectedRoundNo: number }
export interface ActionRequest { requestId: string; action: Action; expectedVersion: number }

const PHASES = ['INSURANCE', 'PLAYER_TURN', 'SETTLED'];
const ACTIONS = ['INSURE', 'DECLINE_INSURANCE', 'HIT', 'STAND', 'DOUBLE', 'SPLIT'];
const OUTCOMES = ['BLACKJACK', 'WIN', 'LOSE', 'PUSH'];
const isCards = (v: unknown, min: number) => Array.isArray(v) && v.length >= min && v.every(isCard);
const isNullableNumber = (v: unknown) => v === null || isNumber(v);

function isHand(v: unknown): v is Hand {
  return isObject(v) && isCards(v.cards, 1) && isNumber(v.stake) && isNumber(v.total) && typeof v.soft === 'boolean'
    && typeof v.blackjack === 'boolean' && typeof v.bust === 'boolean' && typeof v.doubled === 'boolean'
    && typeof v.done === 'boolean' && (v.outcome === null || OUTCOMES.includes(v.outcome as string)) && isNullableNumber(v.payout);
}

export function isRoundView(v: unknown): v is RoundView {
  return isObject(v) && (v.requestId === null || typeof v.requestId === 'string') && isNumber(v.roundId)
    && isNumber(v.roundNo) && isNumber(v.version) && PHASES.includes(v.phase as string)
    && isNumber(v.baseStake) && isNumber(v.insuranceStake)
    && Array.isArray(v.hands) && v.hands.length >= 1 && v.hands.length <= 2 && v.hands.every(isHand)
    && isNumber(v.activeHand) && isCards(v.dealerCards, 1) && isNumber(v.dealerTotal) && typeof v.holeHidden === 'boolean'
    && Array.isArray(v.allowedActions) && v.allowedActions.every((a) => ACTIONS.includes(a as string))
    && isNullableNumber(v.totalStake) && isNullableNumber(v.totalPayout) && isNumber(v.balanceAfter);
}

const isTableState = (v: unknown): v is TableState => isObject(v) && isNumber(v.balance) && isNumber(v.lastRoundNo)
  && (v.round === null || isRoundView(v.round));

export const getState = (userId: number, signal?: AbortSignal) => call('/api/blackjack/state', { signal }, isTableState, userId);

export const startRound = (userId: number, request: StartRequest, signal?: AbortSignal) =>
  call('/api/blackjack/rounds', json('POST', request, signal), isRoundView, userId);

export const act = (userId: number, roundId: number, request: ActionRequest, signal?: AbortSignal) =>
  call(`/api/blackjack/rounds/${roundId}/actions`, json('POST', request, signal), isRoundView, userId);
