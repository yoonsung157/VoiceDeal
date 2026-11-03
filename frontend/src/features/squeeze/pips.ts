/**
 * 스퀴즈 카드의 무늬 배치와 조이는 단계(2026-11-04 사용자 결정, 같은 날 흐름 수정).
 * 카드 그림은 가로 100 × 세로 140 좌표다. 모서리의 숫자·무늬 표시는 다 열 때까지 가려 둔다.
 *  0. 세로: 카드를 아래로 끌어 윗부분(맨 윗줄 무늬)을 살짝 본다. 놓으면 다시 가리고 자동으로 옆으로 돌린다.
 *  1. 가로: 옆으로 돌린 카드를 아래로 끌수록 왼쪽 세로줄 → 가운데 → 전체가 차례로 열리고, 끝까지 끌면 뒤집힌다.
 *  4. 열림
 */
export interface Pip { x: number; y: number }
export interface Area { x: number; y: number; w: number; h: number }
export type SqueezeStage = 0 | 1 | 4;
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

/** 세로로 살짝 볼 때 끝까지 끌면 보이는 윗부분. progress(0~1)만큼만 열린다. */
export const topArea = (progress: number): Area => ({ x: 12, y: 0, w: 76, h: 34 * progress });
/** 가로로 돌린 카드를 progress(0~1)만큼 연 영역. 카드의 왼쪽부터 오른쪽으로 넓어진다(돌린 화면에서는 위에서 아래로). */
export const sideArea = (progress: number): Area => ({ x: 0, y: 0, w: 100 * progress, h: 140 });

/** 그 영역에 보이는 무늬 수. 화면 안내 문구와 테스트에 쓴다. */
export const pipsIn = (rank: string, area: Area) =>
  pipLayout(rank).filter((p) => p.x >= area.x && p.x <= area.x + area.w && p.y >= area.y && p.y <= area.y + area.h).length;
