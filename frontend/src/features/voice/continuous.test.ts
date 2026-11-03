import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { ContinuousListener } from './continuous';
import type { BrowserRecognition } from './inputs';

class FakeRecognition implements BrowserRecognition {
  static all: FakeRecognition[] = [];
  lang = ''; continuous = false; interimResults = true;
  onstart: (() => void) | null = null;
  onresult: BrowserRecognition['onresult'] = null;
  onerror: ((event: { error: string }) => void) | null = null;
  onend: (() => void) | null = null;
  started = false; aborted = false;
  constructor() { FakeRecognition.all.push(this); }
  start() { this.started = true; this.onstart?.(); }
  stop() { this.onend?.(); }
  abort() { this.aborted = true; }
  say(...texts: string[]) {
    const results = texts.map((t) => Object.assign([{ transcript: t }], { isFinal: true }));
    this.onresult?.({ resultIndex: 0, results: Object.assign(results, { length: results.length }) } as never);
  }
}
const last = () => FakeRecognition.all.at(-1)!;
function listener(idleMs = 60_000) {
  const heard = vi.fn(); const state = vi.fn();
  const l = new ContinuousListener(heard, state, FakeRecognition, idleMs);
  return { l, heard, state };
}
beforeEach(() => { vi.useFakeTimers(); FakeRecognition.all = []; });
afterEach(() => vi.useRealTimers());

it('켜면 한국어 연속 인식을 돌리고 문장이 끝날 때마다 바로 넘긴다', () => {
  const { l, heard, state } = listener();
  l.start();
  expect(state).toHaveBeenLastCalledWith({ on: true });
  expect(last()).toMatchObject({ lang: 'ko-KR', continuous: true, interimResults: false, started: true });
  last().say(' 뱅커 오백 ');
  expect(heard).toHaveBeenLastCalledWith('뱅커 오백');
  // 다음 결과 묶음은 resultIndex부터 새 문장만 본다
  last().onresult?.({ resultIndex: 1, results: Object.assign([Object.assign([{ transcript: '뱅커 오백' }], { isFinal: true }), Object.assign([{ transcript: '히트' }], { isFinal: true })], { length: 2 }) } as never);
  expect(heard).toHaveBeenCalledTimes(2);
  expect(heard).toHaveBeenLastCalledWith('히트');
});

it('브라우저가 인식을 끝내면 꺼질 때까지 다시 시작한다', () => {
  const { l } = listener();
  l.start();
  vi.advanceTimersByTime(5000);
  last().onend?.();
  vi.advanceTimersByTime(300);
  expect(FakeRecognition.all).toHaveLength(2);
  expect(last().started).toBe(true);
  l.stop();
  expect(last().aborted).toBe(true);
  vi.advanceTimersByTime(1000);
  expect(FakeRecognition.all).toHaveLength(2);
});

it('권한 거부는 다시 시작하지 않고 끄며 이유를 알린다', () => {
  const { l, state } = listener();
  l.start();
  last().onerror?.({ error: 'not-allowed' });
  expect(l.listening).toBe(false);
  expect(state).toHaveBeenLastCalledWith({ on: false, message: expect.stringContaining('권한') });
  vi.advanceTimersByTime(1000);
  expect(FakeRecognition.all).toHaveLength(1);
});

it('5분 동안 들린 문장이 없으면 꺼지고, 문장이 들리면 다시 5분을 센다', () => {
  const { l, state } = listener(5 * 60_000);
  l.start();
  vi.advanceTimersByTime(4 * 60_000);
  last().say('스탠드');
  vi.advanceTimersByTime(4 * 60_000);
  expect(l.listening).toBe(true);
  vi.advanceTimersByTime(60_000);
  expect(l.listening).toBe(false);
  expect(state).toHaveBeenLastCalledWith({ on: false, message: expect.stringContaining('5분') });
});

it('시작하자마자 끝나기를 거듭하면 무한히 다시 시작하지 않고 끈다', () => {
  const { l, state } = listener();
  l.start();
  for (let i = 0; i < 5; i++) { last().onend?.(); vi.advanceTimersByTime(300); }
  expect(l.listening).toBe(false);
  expect(state).toHaveBeenLastCalledWith({ on: false, message: expect.stringContaining('끊겨') });
});

it('인식을 지원하지 않으면 켜지지 않는다', () => {
  const state = vi.fn();
  new ContinuousListener(vi.fn(), state, null).start();
  expect(state).toHaveBeenLastCalledWith({ on: false, message: expect.stringContaining('지원') });
});
