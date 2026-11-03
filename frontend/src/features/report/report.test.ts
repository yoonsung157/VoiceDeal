import { afterEach, expect, it } from 'vitest';
import { clearClientErrors, recentClientErrors, recordClientError } from '../../shared/errorLog';
import { parseClientErrors, reportError } from './api';

afterEach(() => clearClientErrors());

it('신고 설명은 1~1,000자다', () => {
  expect(reportError('  ')).toBeDefined();
  expect(reportError('가'.repeat(1001))).toBeDefined();
  expect(reportError('스핀이 멈췄어요')).toBeUndefined();
});

it('최근 화면 오류는 20줄까지만 남고 오래된 것부터 지워진다', () => {
  for (let i = 0; i < 25; i++) recordClientError(`오류 ${i}`);
  const lines = recentClientErrors();
  expect(lines).toHaveLength(20);
  expect(lines[0]).toContain('오류 5');
  expect(lines[19]).toContain('오류 24');
});

it('관리자 화면은 JSON 글자의 오류 목록을 줄로 바꾸고, 모양이 다르면 비운다', () => {
  expect(parseClientErrors('["a","b"]')).toEqual(['a', 'b']);
  expect(parseClientErrors('{"a":1}')).toEqual([]);
  expect(parseClientErrors('깨진 글자')).toEqual([]);
  expect(parseClientErrors(null)).toEqual([]);
});
