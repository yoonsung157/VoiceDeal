import type { Side } from './api';

export interface RoadCell { side: Exclude<Side, 'TIE'> | null; ties: number }
export const ROAD_ROWS = 6;
/** 기록판에 보이는 줄 수. 넘치면 가장 최근 줄들만 보인다. */
export const ROAD_COLUMNS = 12;

/**
 * 결과 기록판(빅로드). 같은 쪽이 이어지면 한 줄에 아래로 쌓고, 바뀌면 오른쪽 새 줄에 쓴다.
 * 타이는 칸을 만들지 않고 바로 앞 칸에 횟수만 더한다(첫 판부터 타이면 빈 칸에 표시했다가 다음 승자가 그 칸을 채운다).
 * 한 줄은 ROAD_ROWS칸까지이고 넘치면 같은 쪽을 다음 줄에 이어 쓴다.
 */
export function bigRoad(history: Side[]): RoadCell[][] {
  const columns: RoadCell[][] = [];
  for (const side of history) {
    const column = columns.at(-1);
    const last = column?.at(-1);
    if (side === 'TIE') {
      if (last) last.ties++; else columns.push([{ side: null, ties: 1 }]);
    } else if (last && last.side === null) {
      last.side = side;
    } else if (column && last?.side === side && column.length < ROAD_ROWS) {
      column.push({ side, ties: 0 });
    } else {
      columns.push([{ side, ties: 0 }]);
    }
  }
  return columns;
}
