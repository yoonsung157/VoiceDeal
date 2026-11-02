// 슬롯 API 클라이언트. 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isNumber, isObject, json, lookupRequest } from '../../shared/api/client';

export const SYMBOLS = ['CHERRY', 'LEMON', 'BELL', 'BAR', 'SEVEN', 'WILD'] as const;
export type SlotSymbol = typeof SYMBOLS[number];
export const LINES = ['TOP', 'MIDDLE', 'BOTTOM', 'DIAGONAL_DOWN', 'DIAGONAL_UP'] as const;
export type PayLine = typeof LINES[number];
export type Outcome = 'WIN' | 'LOSE' | 'PUSH';
export interface LineWin { line: PayLine; symbol: SlotSymbol; multiplier: number; payout: number }
export interface SpinResult {
  requestId: string; roundId: number; roundNo: number; stake: number; stops: number[];
  /** 릴별 위→아래 3칸 */
  reels: SlotSymbol[][];
  lineWins: LineWin[]; totalMultiplier: number; outcome: Outcome; payout: number; balanceAfter: number;
}
export interface SlotState { balance: number; lastRoundNo: number }
export interface SpinRequest { requestId: string; stake: number; expectedRoundNo: number }

const isSymbol = (v: unknown): v is SlotSymbol => SYMBOLS.includes(v as SlotSymbol);
const isReels = (v: unknown) => Array.isArray(v) && v.length === 3
  && v.every((reel) => Array.isArray(reel) && reel.length === 3 && reel.every(isSymbol));
const isLineWin = (v: unknown): v is LineWin => isObject(v) && LINES.includes(v.line as PayLine) && isSymbol(v.symbol)
  && isNumber(v.multiplier) && isNumber(v.payout);

export function isSpinResult(v: unknown): v is SpinResult {
  return isObject(v) && typeof v.requestId === 'string' && isNumber(v.roundId) && isNumber(v.roundNo) && isNumber(v.stake)
    && Array.isArray(v.stops) && v.stops.length === 3 && v.stops.every(isNumber) && isReels(v.reels)
    && Array.isArray(v.lineWins) && v.lineWins.every(isLineWin) && isNumber(v.totalMultiplier)
    && ['WIN', 'LOSE', 'PUSH'].includes(v.outcome as string) && isNumber(v.payout) && isNumber(v.balanceAfter);
}

export const getState = (signal?: AbortSignal) => call('/api/slot/state', { signal },
  (b): b is SlotState => isObject(b) && isNumber(b.balance) && isNumber(b.lastRoundNo));

export const spin = (request: SpinRequest, signal?: AbortSignal) =>
  call('/api/slot/spins', json('POST', request, signal), isSpinResult);

/** 처리된 요청의 저장된 결과. 아직 처리되지 않았으면 null. */
export const lookupSpin = (requestId: string) => lookupRequest(requestId, isSpinResult);
