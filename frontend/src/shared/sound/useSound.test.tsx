// @vitest-environment jsdom
import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

const played = vi.hoisted(() => [] as string[]);
vi.mock('./engine', () => ({ playSound: (name: string) => { played.push(name); return true; } }));
import { playSequence, useEnterSound, useGrowSound, useKeySound } from './useSound';

afterEach(() => { cleanup(); played.length = 0; vi.useRealTimers(); });

function Grow({ count, round }: { count: number; round: number }) { useGrowSound(count, 'cardFlip', round); return null; }
function Key({ k }: { k: string | null }) { useKeySound(k, 'lose'); return null; }
function Enter({ phase }: { phase: 'BETTING' | 'CLOSING' | 'SHOWING' }) { useEnterSound(phase, { BETTING: 'bell', CLOSING: 'closed' }); return null; }

it('보이는 수가 늘 때, 새 판(resetKey)은 처음부터 보이는 것이 있으면 한 번만', () => {
  const view = render(<Grow count={2} round={1} />);
  expect(played).toEqual([]);
  view.rerender(<Grow count={3} round={1} />);
  view.rerender(<Grow count={3} round={1} />);
  view.rerender(<Grow count={2} round={2} />);
  view.rerender(<Grow count={4} round={2} />);
  view.rerender(<Grow count={0} round={3} />);
  view.rerender(<Grow count={1} round={3} />);
  expect(played).toEqual(['cardFlip', 'cardFlip', 'cardFlip', 'cardFlip']);
});

it('결과 키가 새로 뜰 때 한 번, 처음부터 있던 결과(새로고침)에는 내지 않는다', () => {
  const view = render(<Key k="r1" />);
  view.rerender(<Key k="r1" />);
  view.rerender(<Key k={null} />);
  view.rerender(<Key k="r2" />);
  expect(played).toEqual(['lose']);
});

it('단계에 들어갈 때 그 단계의 소리를 낸다', () => {
  const view = render(<Enter phase="SHOWING" />);
  view.rerender(<Enter phase="BETTING" />);
  view.rerender(<Enter phase="CLOSING" />);
  view.rerender(<Enter phase="SHOWING" />);
  expect(played).toEqual(['bell', 'closed']);
});

it('차례 소리는 간격대로 나고 취소하면 남은 것이 안 난다', () => {
  vi.useFakeTimers();
  const cancel = playSequence('cardFlip', 3, 100);
  vi.advanceTimersByTime(150);
  cancel();
  vi.advanceTimersByTime(500);
  expect(played).toEqual(['cardFlip', 'cardFlip']);
});
