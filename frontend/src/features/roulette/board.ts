// 규칙은 서버(RouletteWheel)가 정한다. 여기 값은 화면 표시와 요청 전 안내용이다(PROJECT.md "룰렛 규칙").
export const MIN_TOTAL = 100;
export const MAX_TOTAL = 10_000;
export const STAKE_UNIT = 100;

export const RED = new Set([1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36]);
/** 유럽식 휠에서 0부터 시계 방향 칸 순서. */
export const WHEEL_ORDER = [0, 32, 15, 19, 4, 21, 2, 25, 17, 34, 6, 27, 13, 36, 11, 30, 8, 23, 10, 5, 24, 16, 33, 1, 20, 14,
  31, 9, 22, 18, 29, 7, 28, 12, 35, 3, 26];

export const OUTSIDE = ['RED', 'BLACK', 'ODD', 'EVEN', 'LOW', 'HIGH', 'DOZEN_1', 'DOZEN_2', 'DOZEN_3', 'COLUMN_1', 'COLUMN_2', 'COLUMN_3'] as const;
export type OutsideSpot = typeof OUTSIDE[number];
/** 숫자 자리는 "0"~"36"이다. */
export type Spot = OutsideSpot | `${number}`;
export type Color = 'RED' | 'BLACK' | 'GREEN';
/** 자리별 금액. 객체 키라 숫자 자리가 먼저 온다(서버는 순서와 무관하게 처리한다). */
export type Layout = Record<string, number>;

export const color = (n: number): Color => n === 0 ? 'GREEN' : RED.has(n) ? 'RED' : 'BLACK';
export const isSpot = (v: unknown): v is Spot =>
  typeof v === 'string' && (OUTSIDE.includes(v as OutsideSpot) || (/^(0|[1-9]\d?)$/.test(v) && Number(v) <= 36));

export const OUTSIDE_INFO: Record<OutsideSpot, { label: string; short: string; pay: number }> = {
  RED: { label: '빨강', short: '빨강', pay: 2 }, BLACK: { label: '검정', short: '검정', pay: 2 },
  ODD: { label: '홀', short: '홀', pay: 2 }, EVEN: { label: '짝', short: '짝', pay: 2 },
  LOW: { label: '1~18', short: '1~18', pay: 2 }, HIGH: { label: '19~36', short: '19~36', pay: 2 },
  DOZEN_1: { label: '1~12', short: '1st 12', pay: 3 }, DOZEN_2: { label: '13~24', short: '2nd 12', pay: 3 }, DOZEN_3: { label: '25~36', short: '3rd 12', pay: 3 },
  COLUMN_1: { label: '1열', short: '2:1', pay: 3 }, COLUMN_2: { label: '2열', short: '2:1', pay: 3 }, COLUMN_3: { label: '3열', short: '2:1', pay: 3 },
};
export const multiplier = (spot: Spot) => spot in OUTSIDE_INFO ? OUTSIDE_INFO[spot as OutsideSpot].pay : 36;
export const spotName = (spot: Spot) => spot in OUTSIDE_INFO ? OUTSIDE_INFO[spot as OutsideSpot].label : `${spot}번`;

/** 그 숫자가 나오면 이기는 자리인지. 0은 숫자 0만 이긴다. */
export function covers(spot: Spot, n: number): boolean {
  if (!(spot in OUTSIDE_INFO)) return Number(spot) === n;
  if (n === 0) return false;
  switch (spot as OutsideSpot) {
    case 'RED': return RED.has(n);
    case 'BLACK': return !RED.has(n);
    case 'ODD': return n % 2 === 1;
    case 'EVEN': return n % 2 === 0;
    case 'LOW': return n <= 18;
    case 'HIGH': return n >= 19;
    case 'DOZEN_1': return n <= 12;
    case 'DOZEN_2': return n >= 13 && n <= 24;
    case 'DOZEN_3': return n >= 25;
    case 'COLUMN_1': return n % 3 === 1;
    case 'COLUMN_2': return n % 3 === 2;
    case 'COLUMN_3': return n % 3 === 0;
  }
}

/**
 * 판의 칸 위치. h는 가로 판(넓은 화면: 0 왼쪽, 숫자 3행 × 12열, 오른쪽 열 베팅, 아래 다즌·바깥 베팅),
 * v는 세로 판(휴대폰: 0 위, 숫자 12행 × 3열, 아래 열 베팅, 오른쪽 다즌·바깥 베팅). 값은 CSS grid-column/grid-row다.
 */
export interface Cell { spot: Spot; h: [string, string]; v: [string, string] }
const span = (start: number, n: number) => n > 1 ? `${start} / span ${n}` : String(start);
export const BOARD: Cell[] = [
  { spot: '0', h: ['1', span(1, 3)], v: [span(1, 3), '1'] },
  ...Array.from({ length: 36 }, (_, i): Cell => {
    const n = i + 1;
    const col = Math.ceil(n / 3);
    const row = n % 3 === 0 ? 1 : n % 3 === 2 ? 2 : 3;
    return { spot: `${n}` as Spot, h: [String(col + 1), String(row)], v: [String(4 - row), String(col + 1)] };
  }),
  { spot: 'COLUMN_3', h: ['14', '1'], v: ['3', '14'] },
  { spot: 'COLUMN_2', h: ['14', '2'], v: ['2', '14'] },
  { spot: 'COLUMN_1', h: ['14', '3'], v: ['1', '14'] },
  ...(['DOZEN_1', 'DOZEN_2', 'DOZEN_3'] as const).map((spot, i): Cell => ({ spot, h: [span(2 + i * 4, 4), '4'], v: ['4', span(2 + i * 4, 4)] })),
  ...(['LOW', 'EVEN', 'RED', 'BLACK', 'ODD', 'HIGH'] as const).map((spot, i): Cell => ({ spot, h: [span(2 + i * 2, 2), '5'], v: ['5', span(2 + i * 2, 2)] })),
];

export const total = (layout: Layout) => Object.values(layout).reduce((sum, amount) => sum + amount, 0);
export const toBets = (layout: Layout) => Object.entries(layout).filter(([, amount]) => amount > 0)
  .map(([spot, amount]) => ({ spot: spot as Spot, amount }));

/** 돌릴 수 없는 이유. 돌릴 수 있으면 null. */
export function blockReason(layout: Layout, balance: number): string | null {
  const sum = total(layout);
  if (sum === 0) return '판에 칩을 올려 주세요.';
  if (sum < MIN_TOTAL || sum > MAX_TOTAL || Object.values(layout).some((a) => a % STAKE_UNIT !== 0)) return '한 판 합계는 100~10,000칩, 100칩 단위예요.';
  if (sum > balance) return '잔액이 부족해요. 칩을 줄이거나 충전해 주세요.';
  return null;
}
