import { afterEach, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/client';
import { act, getRoom, isRoomList, isRoomView, roomCommand } from './api';
import { hand, other, room } from './fixtures';

afterEach(() => vi.unstubAllGlobals());
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

it('방 상태 형식을 검사한다', () => {
  expect(isRoomView(room)).toBe(true);
  expect(isRoomView({ ...room, hand: null, mySeatNo: null })).toBe(true);
  expect(isRoomView({ ...room, hand: { ...hand, phase: 'DEALING' } })).toBe(false);
  expect(isRoomView({ ...room, hand: { ...hand, myActions: { ALL_IN: 100 } } })).toBe(false);
  expect(isRoomView({ ...room, hand: { ...hand, players: [{ ...other, downCards: null }] } })).toBe(false);
  expect(isRoomView({ ...room, seats: [{ seatNo: 1 }] })).toBe(false);
});

it('방 목록 형식을 검사한다', () => {
  expect(isRoomList({ myRoomId: null, rooms: [{ id: 1, name: 'a', players: 2, inHand: true }] })).toBe(true);
  expect(isRoomList({ myRoomId: 1, rooms: [{ id: 1, name: 'a', players: '2', inHand: true }] })).toBe(false);
});

it('방 조회·명령·행동 주소와 본문', async () => {
  const fetch = vi.fn(async () => json(room));
  vi.stubGlobal('fetch', fetch);
  await getRoom(7);
  await roomCommand(7, 'join', 'r1');
  await act(5, { requestId: 'r2', action: 'HALF', expectedVersion: 3 });
  const calls = fetch.mock.calls as unknown as [string, RequestInit][];
  expect(calls.map(([path]) => path)).toEqual([
    '/api/seven-poker/rooms/7', '/api/seven-poker/rooms/7/join', '/api/seven-poker/rounds/5/actions',
  ]);
  expect(JSON.parse(calls[2][1].body as string)).toEqual({ requestId: 'r2', action: 'HALF', expectedVersion: 3 });
});

it('없는 방은 코드로 구분된다', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => json({ code: 'ROOM_NOT_FOUND', message: '방이 없습니다.' }, 404)));
  await expect(getRoom(9)).rejects.toMatchObject({ code: 'ROOM_NOT_FOUND' });
  await expect(getRoom(9)).rejects.toBeInstanceOf(ApiError);
});
