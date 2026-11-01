/** 칩 종류. 화면 왼쪽부터 놓는 순서이며 색은 styles.css의 `.chip-금액`에 있다. */
export const CHIP_VALUES = [100, 500, 1000, 5000] as const;
export type ChipValue = (typeof CHIP_VALUES)[number];

const LARGEST_FIRST = [...CHIP_VALUES].sort((a, b) => b - a);

/** 금액을 큰 칩부터 나눈 칩 더미. 첫 칩이 맨 아래, 마지막 칩이 맨 위다. */
export function chipStack(stake: number): ChipValue[] {
  const stack: ChipValue[] = [];
  let left = stake;
  for (const value of LARGEST_FIRST) {
    while (left >= value) { stack.push(value); left -= value; }
  }
  return stack;
}

export const chipLabel = (value: number) => value >= 1000 ? `${value / 1000}K` : String(value);
