import { expect, it } from 'vitest';
import { isOverview, isPlaying, isPulse, nextStarted, roomHref, secondsLeft } from './api';

const person = { userId: 2, nickname: '점검B', nameFrame: 'FRAME_NONE' };
const invite = { id: 7, from: person, to: { ...person, userId: 1 }, game: 'HOLDEM', createdAt: '2026-11-05T00:00:00Z', expiresAt: '2026-11-05T00:03:00Z' };

it('서버가 준 친구 목록·요약 형식을 검사한다', () => {
  const overview = { friends: [{ ...person, online: true, room: { game: 'HILO', roomId: 12, name: '점검방' } }, { ...person, userId: 3, online: false, room: null }],
    incoming: [person], outgoing: [], invitesIn: [invite], invitesOut: [] };
  expect(isOverview(overview)).toBe(true);
  expect(isOverview({ ...overview, friends: [{ ...person, online: true, room: { game: 'BLACKJACK', roomId: 1, name: 'x' } }] })).toBe(false);
  expect(isPulse({ incomingRequests: 1, invitesIn: [invite], started: [{ inviteId: 7, game: 'HOLDEM', roomId: 30 }] })).toBe(true);
  expect(isPulse({ incomingRequests: 1, invitesIn: [{ ...invite, game: 'SLOT' }], started: [] })).toBe(false);
});

it('게임별 방 주소와 남은 초', () => {
  expect(roomHref('SEVEN_POKER', 8)).toBe('#/seven-poker/8');
  expect(roomHref('HILO', 9)).toBe('#/hilo/9');
  expect(roomHref('HOLDEM', 10)).toBe('#/holdem/10');
  expect(secondsLeft('2026-11-05T00:03:00Z', Date.parse('2026-11-05T00:02:30Z'))).toBe(30);
  expect(secondsLeft('2026-11-05T00:03:00Z', Date.parse('2026-11-05T00:04:00Z'))).toBe(0);
});

it('받아들여진 초대 방으로는 한 번만, 이미 그 방에 있으면 데려가지 않는다', () => {
  const pulse = { incomingRequests: 0, invitesIn: [], started: [{ inviteId: 7, game: 'HOLDEM' as const, roomId: 30 }, { inviteId: 8, game: 'HILO' as const, roomId: 31 }] };
  expect(nextStarted(pulse, new Set(), '#/')).toEqual(pulse.started[0]);
  expect(nextStarted(pulse, new Set([7]), '#/blackjack')).toEqual(pulse.started[1]);
  expect(nextStarted(pulse, new Set([7]), '#/hilo/31')).toBeNull();
  expect(nextStarted(pulse, new Set([7, 8]), '#/')).toBeNull();
});

it('게임 중인 화면이면 초대 방으로 바로 옮기지 않는다(로비·친구·상점·방 목록은 옮김)', () => {
  // 2026-11-11 점검 ⑰
  for (const hash of ['', '#/', '#/friends', '#/my', '#/shop', '#/admin', '#/seven-poker', '#/holdem', '#/hilo']) {
    expect(isPlaying(hash)).toBe(false);
  }
  for (const hash of ['#/blackjack', '#/baccarat-squeeze', '#/crash', '#/seven-poker/12', '#/holdem/3', '#/hilo/5']) {
    expect(isPlaying(hash)).toBe(true);
  }
});
