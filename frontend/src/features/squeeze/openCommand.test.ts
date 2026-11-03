import { expect, it } from 'vitest';
import { parseOpenCommand } from './openCommand';

it('바로 열기와 한 단계 넘기기를 나눈다', () => {
  expect(parseOpenCommand('바로 열어')).toBe('openNow');
  expect(parseOpenCommand('다 열어')).toBe('openNow');
  expect(parseOpenCommand('바로')).toBe('openNow');
  expect(parseOpenCommand('열어')).toBe('advance');
  expect(parseOpenCommand('조금 올려')).toBe('advance');
  expect(parseOpenCommand('다음')).toBe('advance');
});

it('베팅 문장은 열기 명령이 아니다', () => {
  expect(parseOpenCommand('뱅커 오백')).toBeNull();
  expect(parseOpenCommand('드래곤 천 걸어')).toBeNull();
});
