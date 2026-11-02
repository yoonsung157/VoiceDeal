import type { LineWin, PayLine, SlotSymbol } from './api';

// 규칙은 서버(SlotMachine)가 정한다. 여기 값은 화면 표시와 요청 전 안내용이다(PROJECT.md "슬롯 규칙").
export const MIN_STAKE = 100;
export const MAX_STAKE = 10_000;
export const STAKE_UNIT = 100;
export const STAKE_PRESETS = [100, 500, 1000, 5000, 10_000];

/** pay는 한 줄 금액(스핀 금액 ÷ 5) 기준 배당. 높은 배당부터 적는다. */
export const SYMBOL_INFO: Record<SlotSymbol, { face: string; name: string; pay: number }> = {
  WILD: { face: '🦝', name: '너구리', pay: 200 },
  SEVEN: { face: '7', name: '세븐', pay: 100 },
  BAR: { face: 'BAR', name: '바', pay: 40 },
  BELL: { face: '🔔', name: '벨', pay: 20 },
  LEMON: { face: '🍋', name: '레몬', pay: 10 },
  CHERRY: { face: '🍒', name: '체리', pay: 5 },
};
export const PAYTABLE = Object.entries(SYMBOL_INFO) as [SlotSymbol, typeof SYMBOL_INFO[SlotSymbol]][];

/** 릴 1~3에서 줄이 지나는 행(0 위, 1 가운데, 2 아래). */
export const LINE_ROWS: Record<PayLine, [number, number, number]> = {
  TOP: [0, 0, 0], MIDDLE: [1, 1, 1], BOTTOM: [2, 2, 2], DIAGONAL_DOWN: [0, 1, 2], DIAGONAL_UP: [2, 1, 0],
};
export const LINE_NAMES: Record<PayLine, string> = {
  TOP: '위 줄', MIDDLE: '가운데 줄', BOTTOM: '아래 줄', DIAGONAL_DOWN: '↘ 대각선', DIAGONAL_UP: '↗ 대각선',
};

export const isValidStake = (stake: number) => stake >= MIN_STAKE && stake <= MAX_STAKE && stake % STAKE_UNIT === 0;

/** 스핀할 수 없는 이유. 스핀할 수 있으면 null. */
export function blockReason(stake: number, balance: number): string | null {
  if (!isValidStake(stake)) return '스핀 금액은 100~10,000칩, 100칩 단위예요.';
  if (stake > balance) return '잔액이 부족해요. 금액을 줄이거나 충전해 주세요.';
  return null;
}

/** 100칩씩 올리거나 내린다. 한도를 넘지 않는다. */
export const stepStake = (stake: number, delta: number) => Math.min(MAX_STAKE, Math.max(MIN_STAKE, stake + delta));

/** 당첨 줄이 지나는 칸(`릴-행`). */
export function winningCells(wins: LineWin[]): Set<string> {
  return new Set(wins.flatMap((win) => LINE_ROWS[win.line].map((row, reel) => `${reel}-${row}`)));
}
