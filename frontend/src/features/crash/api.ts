// 크래시 공유 테이블 API(README "크래시 API"). 서버가 판을 계속 진행하고, 화면은 상태를 읽어 배수를 직접 그린다.
import { call, isNumber, isObject, json } from '../../shared/api/client';

export type CrashPhase = 'IDLE' | 'BETTING' | 'RUNNING' | 'SHOWING';
export type BetOutcome = 'WIN' | 'LOSE' | 'PUSH';
/** 내 베팅. cashout·payout·outcome은 멈췄거나 정산된 뒤에만 있다. */
export interface MyBet { stake: number; autoCashout: number | null; cashout: number | null; outcome: BetOutcome | null; payout: number | null }
export interface PlayerBet { nickname: string; stake: number; cashout: number | null; outcome: BetOutcome | null; me: boolean }
/**
 * 테이블 상태. 배수는 startedAt·serverNow·growth로 직접 그린다(배수 = e^(growth·지난 초)).
 * crashPoint는 터진 뒤에만 온다. history는 최근 터진 배수(새것부터)다.
 */
export interface CrashView {
  phase: CrashPhase; roundId: number | null; roundNo: number | null; phaseEndsAt: string | null; startedAt: string | null;
  serverNow: string; bettingSeconds: number; growth: number; maxMultiplier: number; crashPoint: number | null;
  watchers: number; balance: number; myBet: MyBet | null; players: PlayerBet[]; playerCount: number; history: number[];
}
export interface PlaceResponse { requestId: string; roundId: number; stake: number; autoCashout: number | null; balanceAfter: number }
export interface CashoutResponse { requestId: string; roundId: number; multiplier: number; payout: number; balanceAfter: number }

const PHASES = ['IDLE', 'BETTING', 'RUNNING', 'SHOWING'];
const isTime = (v: unknown) => v === null || (typeof v === 'string' && !Number.isNaN(Date.parse(v)));
const isOptionalNumber = (v: unknown) => v === null || v === undefined || isNumber(v);
const isOutcome = (v: unknown) => v === null || v === undefined || v === 'WIN' || v === 'LOSE' || v === 'PUSH';
const isMyBet = (v: unknown): v is MyBet => isObject(v) && isNumber(v.stake) && isOptionalNumber(v.autoCashout)
  && isOptionalNumber(v.cashout) && isOutcome(v.outcome) && isOptionalNumber(v.payout);
const isPlayer = (v: unknown): v is PlayerBet => isObject(v) && typeof v.nickname === 'string' && isNumber(v.stake)
  && isOptionalNumber(v.cashout) && isOutcome(v.outcome) && typeof v.me === 'boolean';

export function isCrashView(v: unknown): v is CrashView {
  return isObject(v) && PHASES.includes(v.phase as string)
    && (v.roundId === null || isNumber(v.roundId)) && (v.roundNo === null || isNumber(v.roundNo))
    && isTime(v.phaseEndsAt) && isTime(v.startedAt) && typeof v.serverNow === 'string' && isTime(v.serverNow)
    && isNumber(v.bettingSeconds) && isNumber(v.growth) && isNumber(v.maxMultiplier) && isOptionalNumber(v.crashPoint)
    && isNumber(v.watchers) && isNumber(v.balance) && (v.myBet === null || v.myBet === undefined || isMyBet(v.myBet))
    && Array.isArray(v.players) && v.players.every(isPlayer) && isNumber(v.playerCount)
    && Array.isArray(v.history) && v.history.every(isNumber);
}

const isPlaceResponse = (v: unknown): v is PlaceResponse => isObject(v) && typeof v.requestId === 'string'
  && isNumber(v.roundId) && isNumber(v.stake) && isNumber(v.balanceAfter);
const isCashoutResponse = (v: unknown): v is CashoutResponse => isObject(v) && typeof v.requestId === 'string'
  && isNumber(v.roundId) && isNumber(v.multiplier) && isNumber(v.payout) && isNumber(v.balanceAfter);

export const getCrash = (signal?: AbortSignal) => call('/api/crash/table', { signal }, isCrashView);
export const placeCrashBet = (request: { requestId: string; roundId: number; stake: number; autoCashout: number | null }) =>
  call('/api/crash/table/bets', json('POST', request), isPlaceResponse);
export const cancelCrashBet = (request: { requestId: string; roundId: number }) =>
  call('/api/crash/table/cancel', json('POST', request), isPlaceResponse);
export const cashOut = (request: { requestId: string; roundId: number }) =>
  call('/api/crash/table/cashout', json('POST', request), isCashoutResponse);

export function crashSocketUrl(location: { protocol: string; host: string }): string {
  return `${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/api/live-tables/ws?game=CRASH`;
}

/** 크래시 테이블의 "바뀜" 알림인지. ping과 모르는 형식은 무시한다. */
export function isCrashChange(data: unknown): boolean {
  if (typeof data !== 'string') return false;
  try {
    const message: unknown = JSON.parse(data);
    return isObject(message) && message.type === 'table-changed' && message.game === 'CRASH';
  } catch {
    return false;
  }
}

/** 오르기 시작한 뒤 elapsedMs의 배수(0.01 내림, 1.00~max). 서버 CrashRules.multiplierAt과 같은 식이다. */
export function multiplierAt(elapsedMs: number, growth: number, max = 100): number {
  const value = Math.exp(growth * Math.max(0, elapsedMs) / 1000);
  return Math.min(max, Math.max(1, Math.floor(value * 100) / 100));
}

/** 배수가 m이 되는 시각(오르기 시작한 뒤 ms). 곡선 그래프의 가로축에 쓴다. */
export const msToReach = (m: number, growth: number) => Math.log(Math.max(1, m)) / growth * 1000;

/** 너구리 모습: 2배 전에는 걷고, 5배 전에는 뛰고, 그 뒤로는 로켓을 타고 날아간다(2026-11-03 사용자 결정). */
export type Stage = 'walk' | 'run' | 'rocket';
export const WALK_UNTIL = 2;
export const RUN_UNTIL = 5;
export const stageOf = (m: number): Stage => m < WALK_UNTIL ? 'walk' : m < RUN_UNTIL ? 'run' : 'rocket';

/** 끝 시각까지 남은 초(올림). 끝 시각이 없으면 null. */
export function secondsUntil(endsAt: string | null, now: number): number | null {
  return endsAt ? Math.max(0, Math.ceil((Date.parse(endsAt) - now) / 1000)) : null;
}

export const formatMultiplier = (m: number) => `${m.toFixed(2)}배`;
/** 원금 포함 받는 칩(서버와 같이 내림). */
export const payoutAt = (stake: number, m: number) => Math.floor(stake * Math.round(m * 100) / 100);

export const MIN_STAKE = 100;
export const STAKE_UNIT = 100;
export const MIN_AUTO = 1.01;

/** 걸 수 없는 이유. 걸 수 있으면 null. */
export function stakeProblem(stake: number, balance: number): string | null {
  if (!Number.isFinite(stake) || stake < MIN_STAKE) return '100칩 이상 걸어 주세요.';
  if (stake % STAKE_UNIT !== 0) return '100칩 단위로 걸어 주세요.';
  if (stake > balance) return '잔액이 부족해요.';
  return null;
}

/** 자동 멈춤 배수 검사. null(직접 멈춤)은 맞다. 1.01~100배, 0.01 단위. */
export function autoProblem(auto: number | null, max = 100): string | null {
  if (auto === null) return null;
  if (!Number.isFinite(auto) || auto < MIN_AUTO || auto > max) return `자동 멈춤은 1.01~${max}배 사이로 정해 주세요.`;
  if (Math.abs(Math.round(auto * 100) - auto * 100) > 1e-6) return '자동 멈춤은 소수 둘째 자리까지만 정할 수 있어요.';
  return null;
}
