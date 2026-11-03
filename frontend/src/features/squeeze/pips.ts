/**
 * 스퀴즈 카드의 무늬 배치와 조이는 단계(2026-11-04 사용자 결정).
 * 카드 그림은 가로 100 × 세로 140 좌표다. 모서리의 숫자·무늬 표시는 다 열 때까지 가려 두고, 단계마다 보이는 영역만 연다.
 *  1. 세로로 살짝 올리기: 윗부분(맨 윗줄 무늬)
 *  2. 가로로 보기: 카드를 옆으로 돌려 왼쪽 세로줄(한쪽 줄 무늬)
 *  3. 더 올리기: 가운데까지(가운데 무늬)
 *  4. 열기: 모서리까지 모두
 */
export interface Pip { x: number; y: number }
export type SqueezeStage = 0 | 1 | 2 | 3 | 4;
export const OPEN: SqueezeStage = 4;

const L = 28, C = 50, R = 72;
const corners = (rows: number[]) => rows.flatMap((y) => [{ x: L, y }, { x: R, y }]);

/** 숫자 카드의 표준 무늬 배치. 그림 카드(J·Q·K)는 무늬 대신 그림 테두리라 빈 배열이다. */
export function pipLayout(rank: string): Pip[] {
  switch (rank) {
    case 'ACE': return [{ x: C, y: 70 }];
    case 'TWO': return [{ x: C, y: 22 }, { x: C, y: 118 }];
    case 'THREE': return [{ x: C, y: 22 }, { x: C, y: 70 }, { x: C, y: 118 }];
    case 'FOUR': return corners([22, 118]);
    case 'FIVE': return [...corners([22, 118]), { x: C, y: 70 }];
    case 'SIX': return corners([22, 70, 118]);
    case 'SEVEN': return [...corners([22, 70, 118]), { x: C, y: 46 }];
    case 'EIGHT': return [...corners([22, 70, 118]), { x: C, y: 46 }, { x: C, y: 94 }];
    case 'NINE': return [...corners([22, 54, 86, 118]), { x: C, y: 70 }];
    case 'TEN': return [...corners([22, 54, 86, 118]), { x: C, y: 38 }, { x: C, y: 102 }];
    default: return [];
  }
}

export const isPicture = (rank: string) => rank === 'JACK' || rank === 'QUEEN' || rank === 'KING';

/** 단계마다 보이는 영역(카드 좌표). 0은 아무것도 안 보인다. */
export const STAGE_AREA: Record<SqueezeStage, { x: number; y: number; w: number; h: number }> = {
  0: { x: 0, y: 0, w: 0, h: 0 },
  1: { x: 12, y: 0, w: 76, h: 34 },
  2: { x: 12, y: 0, w: 28, h: 140 },
  3: { x: 12, y: 0, w: 76, h: 128 },
  4: { x: 0, y: 0, w: 100, h: 140 },
};

/** 그 단계에서 (지금까지 연 영역을 모두 합쳐) 보이는 무늬 수. 화면 안내 문구와 테스트에 쓴다. */
export function visiblePips(rank: string, stage: SqueezeStage): number {
  const areas = ([1, 2, 3, 4] as const).filter((s) => s <= stage).map((s) => STAGE_AREA[s]);
  return pipLayout(rank).filter((p) => areas.some((a) => p.x >= a.x && p.x <= a.x + a.w && p.y >= a.y && p.y <= a.y + a.h)).length;
}

export const STAGE_ACTION: Record<Exclude<SqueezeStage, 4>, string> = {
  0: '세로로 살짝 올리기', 1: '가로로 보기', 2: '더 올리기', 3: '열기',
};
export const STAGE_HINT: Record<SqueezeStage, string> = {
  0: '카드를 위로 끌거나 "세로로 살짝 올리기"를 눌러 윗줄 무늬를 봐요',
  1: '윗줄 무늬가 보여요 · 옆으로 끌거나 "가로로 보기"로 한쪽 줄을 봐요',
  2: '한쪽 줄 무늬가 보여요 · 위로 끌거나 "더 올리기"로 가운데를 봐요',
  3: '가운데까지 보여요 · 끝까지 끌거나 "열기"로 카드를 뒤집어요',
  4: '',
};
