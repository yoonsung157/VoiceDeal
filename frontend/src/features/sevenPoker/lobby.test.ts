import { expect, it } from 'vitest';
import { ROOM_SLOTS, roomPages } from './SevenPokerLobby';

const rooms = (n: number) => Array.from({ length: n }, (_, i) => ({ id: i + 1, name: `방${i + 1}`, players: 1, inHand: false }));

it('방이 없거나 적으면 한 장을 빈방으로 채운다', () => {
  expect(roomPages([])).toEqual([Array(ROOM_SLOTS).fill(null)]);
  const [page] = roomPages(rooms(2));
  expect(page.map((r) => r?.id ?? null)).toEqual([1, 2, null, null, null, null]);
});

it('6개가 넘으면 다음 장으로 넘기고 마지막 장 남는 칸은 빈방이다', () => {
  expect(roomPages(rooms(6))).toHaveLength(1);
  const pages = roomPages(rooms(7));
  expect(pages).toHaveLength(2);
  expect(pages[1].map((r) => r?.id ?? null)).toEqual([7, null, null, null, null, null]);
});
