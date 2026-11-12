import { expect, it, vi } from 'vitest';
import type { Storage } from './storage';
import { REVEAL_SPEED_KEY, RevealSettings } from './revealSpeed';

function settings(saved?: string) {
  const data: Record<string, string> = saved ? { [REVEAL_SPEED_KEY]: saved } : {};
  const storage: Storage = { get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } };
  return { reveal: new RevealSettings(storage), data };
}

it('보통은 그대로, 빠르게는 절반, 즉시는 0으로 기다린다', () => {
  const { reveal } = settings();
  expect(reveal.speed).toBe('normal');
  expect(reveal.ms(1300)).toBe(1300);
  reveal.setSpeed('fast');
  expect(reveal.ms(1300)).toBe(650);
  reveal.setSpeed('instant');
  expect(reveal.ms(1300)).toBe(0);
});

it('저장한 값을 읽고, 모르는 값이면 보통으로 본다', () => {
  expect(settings('fast').reveal.speed).toBe('fast');
  expect(settings('turbo').reveal.speed).toBe('normal');
});

it('바꾸면 구독한 쪽에 알리고, 보통으로 돌리면 저장값을 지운다', () => {
  const { reveal, data } = settings();
  const listener = vi.fn();
  const stop = reveal.subscribe(listener);
  reveal.setSpeed('instant');
  expect(data[REVEAL_SPEED_KEY]).toBe('instant');
  reveal.setSpeed('normal');
  expect(data[REVEAL_SPEED_KEY]).toBeUndefined();
  expect(listener).toHaveBeenCalledTimes(2);
  stop();
  reveal.setSpeed('fast');
  expect(listener).toHaveBeenCalledTimes(2);
});
