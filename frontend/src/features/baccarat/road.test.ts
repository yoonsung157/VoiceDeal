import { expect, it } from 'vitest';
import { bigRoad, ROAD_ROWS } from './road';

const P = 'PLAYER', B = 'BANKER', T = 'TIE';
const sides = (road: ReturnType<typeof bigRoad>) => road.map((column) => column.map((cell) => cell.side?.[0] ?? '-').join(''));

it('같은 쪽이 이어지면 한 줄에 아래로, 바뀌면 새 줄에 쓴다', () => {
  expect(sides(bigRoad([P, P, B, P, P, P, B, B]))).toEqual(['PP', 'B', 'PPP', 'BB']);
});
it('타이는 바로 앞 칸에 횟수만 더한다', () => {
  const road = bigRoad([B, T, T, B, P, T]);
  expect(sides(road)).toEqual(['BB', 'P']);
  expect(road[0][0].ties).toBe(2);
  expect(road[1][0].ties).toBe(1);
});
it('첫 판부터 타이면 다음 승자가 그 칸을 채운다', () => {
  const road = bigRoad([T, P, P]);
  expect(sides(road)).toEqual(['PP']);
  expect(road[0][0]).toEqual({ side: 'PLAYER', ties: 1 });
  expect(sides(bigRoad([T]))).toEqual(['-']);
});
it('한 줄이 넘치면 같은 쪽을 다음 줄에 이어 쓴다', () => {
  expect(sides(bigRoad(Array(ROAD_ROWS + 2).fill(B)))).toEqual(['B'.repeat(ROAD_ROWS), 'BB']);
});
