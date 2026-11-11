// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { SERVER_PROBE_MS, noteServerTrouble, onServerBack, onServerDown, resetServerProbe } from './serverBack';

// /api/health 대신 차례로 정한 결과(true=응답, false=연결 실패)를 돌려준다.
let answers: boolean[] = [];
let calls = 0;
beforeEach(() => {
  vi.useFakeTimers();
  resetServerProbe();
  answers = []; calls = 0;
  vi.stubGlobal('fetch', vi.fn(async () => {
    calls++;
    if (answers.shift() ?? true) return new Response('{}', { status: 200 });
    throw new TypeError('Failed to fetch');
  }));
});
afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); });

it('서버가 응답하지 않다가 돌아오면 3초 간격으로 확인해 한 번만 알린다', async () => {
  answers = [false, false, true];
  const back = vi.fn();
  const stop = onServerBack(back);
  noteServerTrouble();
  noteServerTrouble(); // 이미 확인 중이면 두 번째 확인을 시작하지 않는다.
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS);
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS);
  expect(back).not.toHaveBeenCalled();
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS);
  expect(back).toHaveBeenCalledTimes(1);
  expect(calls).toBe(3);
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS * 3);
  expect(calls).toBe(3); // 돌아온 뒤에는 확인을 멈춘다.
  stop();
});

it('첫 확인부터 서버가 응답하면(요청 하나만 5xx) 알리지 않아 같은 요청을 되풀이하지 않는다', async () => {
  answers = [true];
  const back = vi.fn();
  const stop = onServerBack(back);
  noteServerTrouble();
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS * 3);
  expect(back).not.toHaveBeenCalled();
  expect(calls).toBe(1);
  stop();
});

it('해제한 뒤에는 알림을 받지 않고, 다음 문제 때는 다시 확인한다', async () => {
  answers = [false, true, false, true];
  const back = vi.fn();
  const stop = onServerBack(back);
  noteServerTrouble();
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS * 2);
  expect(back).toHaveBeenCalledTimes(1);
  stop();
  noteServerTrouble();
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS * 2);
  expect(back).toHaveBeenCalledTimes(1);
  expect(calls).toBe(4);
});

it('처음 응답이 없을 때 끊김을 한 번만 알리고, 돌아오면 회복을 알린다', async () => {
  answers = [false, false, true];
  const down = vi.fn();
  const back = vi.fn();
  const stopDown = onServerDown(down);
  const stopBack = onServerBack(back);
  noteServerTrouble();
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS);
  expect(down).toHaveBeenCalledTimes(1);
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS);
  expect(down).toHaveBeenCalledTimes(1); // 계속 응답이 없어도 다시 알리지 않는다.
  expect(back).not.toHaveBeenCalled();
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS);
  expect(back).toHaveBeenCalledTimes(1);
  stopDown(); stopBack();
});

it('첫 확인부터 응답하면 끊김을 알리지 않는다', async () => {
  answers = [true];
  const down = vi.fn();
  const stop = onServerDown(down);
  noteServerTrouble();
  await vi.advanceTimersByTimeAsync(SERVER_PROBE_MS * 2);
  expect(down).not.toHaveBeenCalled();
  stop();
});
