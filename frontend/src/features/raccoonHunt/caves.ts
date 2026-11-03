// 규칙은 서버(RaccoonHuntGame)가 정한다. 여기 값은 화면 표시와 요청 전 안내용이다(PROJECT.md "너구리 찾기 규칙").
export const MIN_STAKE = 100;
export const STAKE_UNIT = 100;
export const PAYOUT_TENTHS = 29;

export const CAVES = [1, 2, 3] as const;
export type Cave = typeof CAVES[number];
export const CAVE_LABELS: Record<Cave, string> = { 1: '왼쪽 동굴', 2: '가운데 동굴', 3: '오른쪽 동굴' };

export const isCave = (v: unknown): v is Cave => v === 1 || v === 2 || v === 3;
/** 맞혔을 때 받는 칩(원금 포함 2.9배). 100칩 단위라 항상 정수다. */
export const winPayout = (stake: number) => stake * PAYOUT_TENTHS / 10;

/** 금액에 칩을 더한다. 최대 금액은 없다(잔액까지, 2026-11-03 사용자 결정 "싹다 배팅제한 없애고"). 잔액을 넘으면 넘지 않는 만큼만 더하고, 더할 수 없으면 null. */
export function addChip(stake: number, amount: number, balance = Number.POSITIVE_INFINITY): number | null {
  const room = Math.floor(balance / STAKE_UNIT) * STAKE_UNIT - stake;
  // 잔액을 모르면(Infinity) 나머지 계산이 NaN이 되므로 그때는 그대로 더한다.
  const add = Math.min(amount, Number.isFinite(room) ? room - (room % STAKE_UNIT) : amount);
  return add < MIN_STAKE ? null : stake + add;
}

/** 시작할 수 없는 이유. 시작할 수 있으면 null. */
export function blockReason(cave: Cave | null, stake: number, balance: number): string | null {
  if (!cave) return '너구리가 나올 동굴을 골라 주세요.';
  if (stake < MIN_STAKE) return '칩을 올려 주세요.';
  if (stake > balance) return '잔액이 부족해요. 칩을 줄이거나 충전해 주세요.';
  return null;
}

/**
 * 땅굴 속에서 너구리가 지나가는 동굴 순서(연출용). 들어간 동굴에서 시작해 나온 동굴에서 끝나고,
 * 사이에 다른 동굴 아래를 3~4번 지난다. 같은 판은 언제나 같은 길이 되도록 판 번호로 정한다.
 */
export function huntPath(entry: Cave, exit: Cave, seed: number): Cave[] {
  let state = (Math.abs(Math.trunc(seed)) * 2654435761 + 12345) >>> 0;
  const next = () => { state = (state * 1103515245 + 12345) >>> 0; return state >>> 16; };
  const path: Cave[] = [entry];
  const hops = 3 + (next() % 2);
  for (let i = 0; i < hops; i++) {
    const others = CAVES.filter((c) => c !== path[path.length - 1]);
    // 마지막 중간 칸이 나올 동굴이면 끝에서 제자리에 머무르게 되므로 피한다.
    const choices = i === hops - 1 ? others.filter((c) => c !== exit) : others;
    path.push(choices[next() % choices.length]);
  }
  path.push(exit);
  return path;
}
