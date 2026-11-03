// 규칙은 서버(SicBoSpot·SicBoGame)가 정한다. 여기 값은 화면 표시와 요청 전 안내용이다(PROJECT.md "다이사이 규칙").
export const MIN_STAKE = 100;
export const STAKE_UNIT = 100;
export const CHIPS = [100, 500, 1000, 5000, 10_000, 50_000, 100_000];

const FACES = [1, 2, 3, 4, 5, 6] as const;
const TOTALS = Array.from({ length: 14 }, (_, i) => i + 4);
const PAIRS = FACES.flatMap((a) => FACES.filter((b) => b > a).map((b) => `${a}${b}`));

export const SPOTS = [
  'SMALL', 'BIG', 'ODD', 'EVEN', 'ANY_TRIPLE',
  ...TOTALS.map((n) => `TOTAL_${n}`),
  ...FACES.map((n) => `SINGLE_${n}`),
  ...FACES.map((n) => `DOUBLE_${n}`),
  ...FACES.map((n) => `TRIPLE_${n}`),
  ...PAIRS.map((p) => `PAIR_${p}`),
] as const;
export type Spot = string;

/** 원금 제외 배당. 합계 4·17 60배, 5·16 30배, 6·15 17배, 7·14 12배, 8·13 8배, 9~12 6배. */
export const totalOdds = (n: number) => [60, 30, 17, 12, 8, 6, 6][Math.min(n - 4, 17 - n)];

export interface SpotInfo { label: string; odds: string }

export function spotInfo(spot: Spot): SpotInfo {
  const [kind, arg = ''] = spot.split(/_(?=\d)/);
  switch (kind) {
    case 'SMALL': return { label: '소 4~10', odds: '1:1' };
    case 'BIG': return { label: '대 11~17', odds: '1:1' };
    case 'ODD': return { label: '홀', odds: '1:1' };
    case 'EVEN': return { label: '짝', odds: '1:1' };
    case 'ANY_TRIPLE': return { label: '아무 트리플', odds: '30:1' };
    case 'TOTAL': return { label: `합계 ${arg}`, odds: `${totalOdds(Number(arg))}:1` };
    case 'SINGLE': return { label: `숫자 ${arg}`, odds: '1~3:1' };
    case 'DOUBLE': return { label: `${arg} 더블`, odds: '10:1' };
    case 'TRIPLE': return { label: `${arg} 트리플`, odds: '180:1' };
    case 'PAIR': return { label: `${arg[0]}·${arg[1]} 조합`, odds: '5:1' };
    default: return { label: spot, odds: '' };
  }
}

/** 주사위 세 개에서 이기는 자리(화면 강조용, 서버 규칙과 같다). */
export function winningSpots(dice: number[]): Set<Spot> {
  const total = dice[0] + dice[1] + dice[2];
  const triple = dice[0] === dice[1] && dice[1] === dice[2];
  const count = (face: number) => dice.filter((d) => d === face).length;
  const wins = new Set<Spot>();
  if (!triple) {
    wins.add(total <= 10 ? 'SMALL' : 'BIG');
    wins.add(total % 2 === 1 ? 'ODD' : 'EVEN');
  } else {
    wins.add('ANY_TRIPLE');
    wins.add(`TRIPLE_${dice[0]}`);
  }
  if (total >= 4 && total <= 17) wins.add(`TOTAL_${total}`);
  for (const face of FACES) {
    if (count(face) > 0) wins.add(`SINGLE_${face}`);
    if (count(face) >= 2) wins.add(`DOUBLE_${face}`);
  }
  for (const pair of PAIRS) if (count(Number(pair[0])) > 0 && count(Number(pair[1])) > 0) wins.add(`PAIR_${pair}`);
  return wins;
}

export type Bets = Partial<Record<Spot, number>>;
export const betTotal = (bets: Bets) => Object.values(bets).reduce<number>((sum, v) => sum + (v ?? 0), 0);
export const betList = (bets: Bets) => SPOTS.filter((spot) => bets[spot]).map((spot) => ({ spot, stake: bets[spot]! }));

/** 자리에 칩을 더한다. 최대 금액은 없다(잔액까지, 2026-11-03 사용자 결정 "싹다 배팅제한 없애고"). 한 판 합계가 잔액을 넘으면 넘지 않는 만큼만 더하고, 더할 수 없으면 null. */
export function addChip(bets: Bets, spot: Spot, amount: number, balance = Number.POSITIVE_INFINITY): Bets | null {
  const room = Math.floor(balance / STAKE_UNIT) * STAKE_UNIT - betTotal(bets);
  // 잔액을 모르면(Infinity) 나머지 계산이 NaN이 되므로 그때는 그대로 더한다.
  const add = Math.min(amount, Number.isFinite(room) ? room - (room % STAKE_UNIT) : amount);
  if (add < MIN_STAKE) return null;
  return { ...bets, [spot]: (bets[spot] ?? 0) + add };
}

/** 굴릴 수 없는 이유. 굴릴 수 있으면 null. */
export function blockReason(bets: Bets, balance: number): string | null {
  const total = betTotal(bets);
  if (total === 0) return '칩을 올릴 자리를 골라 주세요.';
  if (total > balance) return '잔액이 부족해요. 칩을 줄이거나 충전해 주세요.';
  return null;
}
