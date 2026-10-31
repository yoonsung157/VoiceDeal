import { ApiError, UncertainError } from '../../shared/api/client';
import type { Action, RoundView } from './api';

// 서버 BlackjackRules와 같은 한도. 최종 검증은 서버가 한다.
export const MIN_STAKE = 100;
export const MAX_STAKE = 10_000;
export const STAKE_UNIT = 100;

/** 금액을 더하되 최대 베팅과 잔액(100 단위로 내림) 중 작은 값을 넘지 않게 한다. */
export function addStake(stake: number, amount: number, balance: number): number {
  const limit = Math.min(MAX_STAKE, Math.floor(balance / STAKE_UNIT) * STAKE_UNIT);
  return Math.max(0, Math.min(limit, stake + amount));
}

/** 시작할 수 없는 이유. 시작 가능하면 null. */
export function stakeBlock(stake: number, balance: number): string | null {
  if (stake < MIN_STAKE) return '100칩 이상 걸어 주세요.';
  if (stake % STAKE_UNIT !== 0 || stake > MAX_STAKE) return '베팅은 100~10,000칩, 100칩 단위예요.';
  if (stake > balance) return '잔액이 부족해요.';
  return null;
}

/** 행동으로 더 빠지는 칩. 보험은 원 베팅의 절반, 더블은 지금 손의 베팅, 스플릿은 원 베팅만큼이다. */
export function actionCost(round: RoundView, action: Action): number {
  if (action === 'INSURE') return round.baseStake / 2;
  if (action === 'DOUBLE') return round.hands[round.activeHand]?.stake ?? 0;
  if (action === 'SPLIT') return round.baseStake;
  return 0;
}

/**
 * next가 지금 보여 주는 판보다 새 상태인지. 판 번호가 크거나, 같은 판이면 버전이 커야 한다.
 * 늦게 도착한 응답이나 같은 요청의 재전송 결과가 이미 진행된 화면을 되돌리지 않게 한다.
 */
export function isNewer(current: RoundView | null, next: RoundView): boolean {
  if (!current) return true;
  if (next.roundNo !== current.roundNo) return next.roundNo > current.roundNo;
  return next.version > current.version;
}

export interface SendDeps { wait: (ms: number) => Promise<void>; timeoutMs: number; retryDelaysMs: number[] }

async function withTimeout<T>(ms: number, run: (signal: AbortSignal) => Promise<T>): Promise<T> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), ms);
  try { return await run(controller.signal); } finally { clearTimeout(timer); }
}

/**
 * 같은 요청(같은 요청 ID·본문)을 응답이 확실해질 때까지 다시 보낸다.
 * 서버는 처리된 요청이면 저장된 결과를 돌려주므로 칩과 판은 한 번만 바뀐다.
 * 서버가 거절(ApiError)하면 처리되지 않았음이 확실하므로 바로 던진다.
 */
export async function sendSame<T>(deps: SendDeps, send: (signal: AbortSignal) => Promise<T>,
  onRetry?: (attempt: number) => void): Promise<T> {
  for (let attempt = 0; ; attempt++) {
    try {
      return await withTimeout(deps.timeoutMs, send);
    } catch (error) {
      if (error instanceof ApiError) throw error;
      if (attempt >= deps.retryDelaysMs.length) throw new UncertainError('결과를 아직 확인하지 못했어요.');
      onRetry?.(attempt + 1);
      await deps.wait(deps.retryDelaysMs[attempt]);
    }
  }
}
