import { expect, it } from 'vitest';
import { summarize, toMarkdown, toTrial } from './trials';
import type { Trial } from './trials';

it('띄어쓰기와 문장부호 차이만 있으면 일치로 본다', () => {
  const trial = toTrial({ phase: 'success', result: { source: 'browser', transcript: '뱅커에 500 칩.' }, latencyMs: 420 }, 'browser', '뱅커에 500칩');
  expect(trial).toMatchObject({ match: true, latencyMs: 420 });
});
it('가짜 응답은 같은 문장이어도 일치로 집계하지 않는다', () => {
  const trial = toTrial({ phase: 'success', result: { source: 'mock', transcript: '뱅커에 500칩' } }, 'mock', '뱅커에 500칩');
  expect(trial?.match).toBe(false);
});
it('실패는 기록하고 취소는 기록하지 않는다', () => {
  expect(toTrial({ phase: 'error', message: '네트워크' }, 'browser', '게임 시작')).toMatchObject({ error: '네트워크', match: false });
  expect(toTrial({ phase: 'canceled' }, 'browser', '게임 시작')).toBeUndefined();
});
it('실제 인식만 집계하고 표를 만든다', () => {
  const trials: Trial[] = [
    { mode: 'browser', expected: '게임 시작', transcript: '게임 시작', latencyMs: 300, match: true },
    { mode: 'browser', expected: '타이에 천 칩', transcript: '타이에 1000칩', latencyMs: 500, match: false },
    { mode: 'browser', expected: '베팅 취소', error: '말소리를 인식하지 못했어요.', match: false },
    { mode: 'mock', expected: '뱅커에 500칩', transcript: '뱅커에 500칩', latencyMs: 1, match: false },
  ];
  expect(summarize(trials)).toEqual({ total: 3, matched: 1, failed: 1, medianMs: 300 });
  const markdown = toMarkdown(trials, 'Chrome');
  expect(markdown).toContain('실제 인식 3회 · 일치 1회 · 실패 1회');
  expect(markdown).toContain('| 2 | 실제 | 타이에 천 칩 | 타이에 1000칩 | X | 500 |');
  expect(markdown).toContain('| 4 | 가짜 |');
});
