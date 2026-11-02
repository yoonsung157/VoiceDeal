import { expect, it } from 'vitest';
import { ROOM_SLOTS, roomSlots } from './SevenPokerLobby';

const rooms = (n: number) => Array.from({ length: n }, (_, i) => ({ id: i + 1, name: `방${i + 1}`, players: 1, inHand: false }));
const ids = (n: number) => roomSlots(rooms(n)).map((r) => r?.id ?? null);

it('방이 없거나 적으면 최소 칸 수까지 빈방으로 채운다', () => {
  expect(roomSlots([])).toEqual(Array(ROOM_SLOTS).fill(null));
  expect(ids(2)).toEqual([1, 2, null, null]);
});

it('방이 최소 칸 수 이상이면 한 줄에 모두 두고 끝에 빈방 한 칸을 붙인다', () => {
  expect(ids(4)).toEqual([1, 2, 3, 4, null]);
  expect(ids(7)).toEqual([1, 2, 3, 4, 5, 6, 7, null]);
});
