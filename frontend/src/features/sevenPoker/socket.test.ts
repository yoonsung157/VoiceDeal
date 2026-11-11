import { expect, it, vi } from 'vitest';
import { RECONNECT_DELAYS_MS, isRelevant, socketUrl, watchChanges } from './socket';
import type { SocketLike } from './socket';

class FakeSocket implements SocketLike {
  onopen: (() => void) | null = null;
  onmessage: ((event: { data: unknown }) => void) | null = null;
  onclose: (() => void) | null = null;
  closed = false;
  close() { this.closed = true; }
}

function harness(roomId: number | null) {
  const sockets: FakeSocket[] = [];
  const timers: { run: () => void; ms: number }[] = [];
  const onChange = vi.fn();
  const statuses: string[] = [];
  const onTrouble = vi.fn();
  const stop = watchChanges({
    roomId, url: 'ws://x', onChange, onStatus: (s) => statuses.push(s), onTrouble,
    create: () => { const s = new FakeSocket(); sockets.push(s); return s; },
    schedule: (run, ms) => { timers.push({ run, ms }); return () => {}; },
  });
  return { sockets, timers, onChange, statuses, onTrouble, stop };
}

it('주소는 페이지 프로토콜을 따른다', () => {
  expect(socketUrl(3, { protocol: 'https:', host: 'a.io' })).toBe('wss://a.io/api/seven-poker/ws?roomId=3');
  expect(socketUrl(null, { protocol: 'http:', host: '127.0.0.1:5173' })).toBe('ws://127.0.0.1:5173/api/seven-poker/ws');
});

it('방 알림은 그 방 것만, 로비는 목록 알림만 받는다', () => {
  expect(isRelevant('{"type":"room-changed","roomId":3}', 3)).toBe(true);
  expect(isRelevant('{"type":"room-changed","roomId":4}', 3)).toBe(false);
  expect(isRelevant('{"type":"rooms-changed"}', 3)).toBe(false);
  expect(isRelevant('{"type":"rooms-changed"}', null)).toBe(true);
  expect(isRelevant('not json', null)).toBe(false);
  expect(isRelevant(42, null)).toBe(false);
});

it('연결되면 상태를 다시 읽고, 알림마다 다시 읽는다', () => {
  const h = harness(3);
  h.sockets[0].onopen?.();
  expect(h.onChange).toHaveBeenCalledTimes(1);
  h.sockets[0].onmessage?.({ data: '{"type":"room-changed","roomId":3}' });
  h.sockets[0].onmessage?.({ data: '{"type":"room-changed","roomId":8}' });
  expect(h.onChange).toHaveBeenCalledTimes(2);
  expect(h.statuses).toEqual(['connecting', 'live']);
});

it('끊기면 점점 늦게 다시 붙고, 붙으면 다시 읽고 대기 시간을 처음으로 돌린다', () => {
  const h = harness(3);
  h.sockets[0].onclose?.();
  h.timers[0].run();
  h.sockets[1].onclose?.();
  expect(h.timers.map((t) => t.ms)).toEqual(RECONNECT_DELAYS_MS.slice(0, 2));
  h.timers[1].run();
  h.sockets[2].onopen?.();
  expect(h.onChange).toHaveBeenCalledTimes(1);
  h.sockets[2].onclose?.();
  expect(h.timers[2].ms).toBe(RECONNECT_DELAYS_MS[0]);
  expect(h.statuses).toContain('down');
});

it('멈추면 연결을 닫고 다시 붙지 않는다', () => {
  const h = harness(null);
  h.stop();
  expect(h.sockets[0].closed).toBe(true);
  h.sockets[0].onclose?.();
  expect(h.timers).toHaveLength(0);
});

it('저절로 끊기면 끊길 때마다 서버 확인에 알리고, 일부러 닫으면 알리지 않는다', () => {
  const h = harness(3);
  h.sockets[0].onclose?.();
  expect(h.onTrouble).toHaveBeenCalledTimes(1);
  h.timers[0].run();
  h.sockets[1].onclose?.();
  expect(h.onTrouble).toHaveBeenCalledTimes(2);
  h.timers[1].run();
  h.stop();
  h.sockets[2].onclose?.();
  expect(h.onTrouble).toHaveBeenCalledTimes(2);
});
