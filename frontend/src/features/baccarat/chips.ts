/**
 * 칩 종류. 화면 왼쪽부터 놓는 순서이며 색은 styles.css의 `.chip-금액`에 있다.
 * 큰 칩(10K·50K·100K)은 최대 베팅이 없는 바카라만 쓴다(2026-11-03 사용자 지시 "칩도 늘리자"). 다른 게임은 한도가 10,000칩이라 5K까지다.
 */
export const CHIP_VALUES = [100, 500, 1000, 5000] as const;
export const BIG_CHIP_VALUES = [100, 500, 1000, 5000, 10_000, 50_000, 100_000] as const;
export type ChipValue = (typeof BIG_CHIP_VALUES)[number];

/** 금액을 큰 칩부터 나눈 칩 더미. 첫 칩이 맨 아래, 마지막 칩이 맨 위다. values는 그 게임이 쓰는 칩이다. */
export function chipStack(stake: number, values: readonly ChipValue[] = CHIP_VALUES): ChipValue[] {
  const stack: ChipValue[] = [];
  let left = stake;
  for (const value of [...values].sort((a, b) => b - a)) {
    while (left >= value) { stack.push(value); left -= value; }
  }
  return stack;
}

export const chipLabel = (value: number) => value >= 1000 ? `${value / 1000}K` : String(value);
