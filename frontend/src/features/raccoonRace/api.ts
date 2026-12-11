// 너구리 경주 공유 테이블 API(docs/개발가이드.md "너구리 경주 API"). 서버가 판을 계속 진행하고, 화면은 구간 시각으로 너구리 자리를 직접 그린다.
import { call, isNumber, isObject, json } from '../../shared/api/client';

export type RacePhase = 'IDLE' | 'BETTING' | 'RUNNING' | 'SHOWING';
export type BetOutcome = 'WIN' | 'LOSE';
/** 너구리 번호(1~3). */
export type Lane = 1 | 2 | 3;
export const LANES: Lane[] = [1, 2, 3];
/** 너구리 이름과 털빛. 음성으로도 이 이름·색으로 고를 수 있다. */
export const RACERS: Record<Lane, { name: string; color: string }> = {
  1: { name: '밤톨', color: '갈색' },
  2: { name: '잿빛', color: '회색' },
  3: { name: '단풍', color: '빨강' },
};

/** 내 베팅. payout·outcome은 정산된 뒤에만 있다. */
export interface MyBet { lane: Lane; stake: number; outcome: BetOutcome | null; payout: number | null }
export interface PlayerBet { nickname: string; lane: Lane; stake: number; outcome: BetOutcome | null; me: boolean }
/**
 * 테이블 상태. splits는 출발한 뒤에만 오고(너구리마다 8구간 통과 시각, 출발 뒤 ms), winner는 결과를 보여 줄 때만 온다.
 * laneTotals는 너구리마다 이번 판에 걸린 칩 합, history는 최근 1등(새것부터)이다.
 */
export interface RaceView {
  phase: RacePhase; roundId: number | null; roundNo: number | null; phaseEndsAt: string | null; startedAt: string | null;
  serverNow: string; bettingSeconds: number; payout: number; splits: number[][] | null; winner: Lane | null;
  watchers: number; balance: number; myBet: MyBet | null; players: PlayerBet[]; playerCount: number;
  laneTotals: number[]; history: Lane[];
}
export interface PlaceResponse { requestId: string; roundId: number; lane: Lane; stake: number; balanceAfter: number }

const PHASES = ['IDLE', 'BETTING', 'RUNNING', 'SHOWING'];
const isTime = (v: unknown) => v === null || (typeof v === 'string' && !Number.isNaN(Date.parse(v)));
const isOptionalNumber = (v: unknown) => v === null || v === undefined || isNumber(v);
const isLane = (v: unknown): v is Lane => v === 1 || v === 2 || v === 3;
const isOutcome = (v: unknown) => v === null || v === undefined || v === 'WIN' || v === 'LOSE';
const isMyBet = (v: unknown): v is MyBet => isObject(v) && isLane(v.lane) && isNumber(v.stake) && isOutcome(v.outcome) && isOptionalNumber(v.payout);
const isPlayer = (v: unknown): v is PlayerBet => isObject(v) && typeof v.nickname === 'string' && isLane(v.lane) && isNumber(v.stake)
  && isOutcome(v.outcome) && typeof v.me === 'boolean';
const isSplits = (v: unknown) => v === null || v === undefined
  || (Array.isArray(v) && v.length === 3 && v.every((lane) => Array.isArray(lane) && lane.length > 0 && lane.every(isNumber)));

export function isRaceView(v: unknown): v is RaceView {
  return isObject(v) && PHASES.includes(v.phase as string)
    && (v.roundId === null || isNumber(v.roundId)) && (v.roundNo === null || isNumber(v.roundNo))
    && isTime(v.phaseEndsAt) && isTime(v.startedAt) && typeof v.serverNow === 'string' && isTime(v.serverNow)
    && isNumber(v.bettingSeconds) && isNumber(v.payout) && isSplits(v.splits)
    && (v.winner === null || v.winner === undefined || isLane(v.winner))
    && isNumber(v.watchers) && isNumber(v.balance) && (v.myBet === null || v.myBet === undefined || isMyBet(v.myBet))
    && Array.isArray(v.players) && v.players.every(isPlayer) && isNumber(v.playerCount)
    && Array.isArray(v.laneTotals) && v.laneTotals.every(isNumber) && Array.isArray(v.history) && v.history.every(isLane);
}

const isPlaceResponse = (v: unknown): v is PlaceResponse => isObject(v) && typeof v.requestId === 'string'
  && isNumber(v.roundId) && isLane(v.lane) && isNumber(v.stake) && isNumber(v.balanceAfter);

export const getRace = (signal?: AbortSignal) => call('/api/raccoon-race/table', { signal }, isRaceView);
export const placeRaceBet = (request: { requestId: string; roundId: number; lane: Lane; stake: number }) =>
  call('/api/raccoon-race/table/bets', json('POST', request), isPlaceResponse);
export const cancelRaceBet = (request: { requestId: string; roundId: number }) =>
  call('/api/raccoon-race/table/cancel', json('POST', request), isPlaceResponse);

export function raceSocketUrl(location: { protocol: string; host: string }): string {
  return `${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/api/live-tables/ws?game=RACCOON_RACE`;
}

/** 경주 테이블의 "바뀜" 알림인지. ping과 모르는 형식은 무시한다. */
export function isRaceChange(data: unknown): boolean {
  if (typeof data !== 'string') return false;
  try {
    const message: unknown = JSON.parse(data);
    return isObject(message) && message.type === 'table-changed' && message.game === 'RACCOON_RACE';
  } catch {
    return false;
  }
}

/**
 * 출발 뒤 elapsedMs에 너구리가 간 거리(0~1). 구간 통과 시각 사이는 고르게 달린다고 보고 잇는다.
 * splits[k]에 (k+1)/구간 수 지점을 지나고, 마지막 값이 도착이다.
 */
export function progressAt(splits: number[], elapsedMs: number): number {
  if (elapsedMs <= 0) return 0;
  const segments = splits.length;
  let previousTime = 0;
  for (let k = 0; k < segments; k++) {
    const t = splits[k];
    if (elapsedMs < t) {
      return (k + (elapsedMs - previousTime) / Math.max(1, t - previousTime)) / segments;
    }
    previousTime = t;
  }
  return 1;
}

/** elapsedMs에 앞선 순서(1등부터 너구리 번호). 도착한 너구리는 먼저 도착한 순서다. */
export function standings(splits: number[][], elapsedMs: number): Lane[] {
  const finish = (lane: Lane) => splits[lane - 1][splits[lane - 1].length - 1];
  return [...LANES].sort((a, b) => {
    const pa = progressAt(splits[a - 1], elapsedMs);
    const pb = progressAt(splits[b - 1], elapsedMs);
    if (pa >= 1 && pb >= 1) return finish(a) - finish(b);
    return pb - pa;
  });
}

/** 끝 시각까지 남은 초(올림). 끝 시각이 없으면 null. */
export function secondsUntil(endsAt: string | null, now: number): number | null {
  return endsAt ? Math.max(0, Math.ceil((Date.parse(endsAt) - now) / 1000)) : null;
}

/** 원금 포함 받는 칩(2.9배, 100칩 단위라 나누어떨어진다). */
export const payoutOf = (stake: number) => Math.floor(stake * 29 / 10);

export const MIN_STAKE = 100;
export const STAKE_UNIT = 100;

/** 걸 수 없는 이유. 걸 수 있으면 null. */
export function stakeProblem(stake: number, balance: number): string | null {
  if (!Number.isFinite(stake) || stake < MIN_STAKE) return '100칩 이상 걸어 주세요.';
  if (stake % STAKE_UNIT !== 0) return '100칩 단위로 걸어 주세요.';
  if (stake > balance) return '잔액이 부족해요.';
  return null;
}
