import type { Side } from './api';

// 서버 BaccaratSettlement와 같은 한도. 최종 검증은 서버가 한다.
export const MIN_STAKE = 100;
export const MAX_STAKE = 10_000;
export const STAKE_UNIT = 100;
export const TOP_UP_BELOW = 100;

export interface BetSelection { target: Side | null; stake: number }
export const EMPTY_BET: BetSelection = { target: null, stake: 0 };

export const selectTarget = (bet: BetSelection, target: Side): BetSelection => ({ ...bet, target });

/** 금액을 더하되 최대 베팅과 잔액(100 단위로 내림) 중 작은 값을 넘지 않게 한다. */
export function addStake(bet: BetSelection, amount: number, balance: number): BetSelection {
  const limit = Math.min(MAX_STAKE, Math.floor(balance / STAKE_UNIT) * STAKE_UNIT);
  return { ...bet, stake: Math.max(0, Math.min(limit, bet.stake + amount)) };
}

export const removeStake = (bet: BetSelection, amount: number): BetSelection => ({ ...bet, stake: Math.max(0, bet.stake - amount) });

export const clearStake =(bet: BetSelection): BetSelection => ({ ...bet, stake: 0 });

/** 시작할 수 없는 이유. 시작 가능하면 null. */
export function blockReason(bet: BetSelection, balance: number): string | null {
  if (!bet.target) return '베팅할 곳을 골라 주세요.';
  if (bet.stake < MIN_STAKE) return '100칩 이상 걸어 주세요.';
  if (bet.stake % STAKE_UNIT !== 0 || bet.stake > MAX_STAKE) return '베팅은 100~10,000칩, 100칩 단위예요.';
  if (bet.stake > balance) return '잔액이 부족해요.';
  return null;
}

export const SIDE_LABELS: Record<Side, string> = { PLAYER: '플레이어', BANKER: '뱅커', TIE: '타이' };
