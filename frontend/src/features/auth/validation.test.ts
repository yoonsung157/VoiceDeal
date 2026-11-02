import { expect, it } from 'vitest';
import { loginIdError, nicknameError, normalizeLoginId, passwordError } from './validation';

it('아이디는 앞뒤 공백을 지우고 소문자로 맞춘다', () => {
  expect(normalizeLoginId('  Tester_01 ')).toBe('tester_01');
  expect(loginIdError('  Tester_01 ')).toBeUndefined();
});
it.each(['abc', 'has-dash', 'has space', 'a'.repeat(21), '한글아이디'])('잘못된 아이디 %s 를 거절한다', (value) => {
  expect(loginIdError(value)).toBeDefined();
});
it('비밀번호는 8자 이상이고 UTF-8 72바이트 이하다', () => {
  expect(passwordError('1234567')).toBeDefined();
  expect(passwordError('12345678')).toBeUndefined();
  expect(passwordError('a'.repeat(72))).toBeUndefined();
  expect(passwordError('a'.repeat(73))).toBeDefined();
  expect(passwordError('가'.repeat(24))).toBeUndefined();
  expect(passwordError('가'.repeat(25))).toBeDefined();
});
it('닉네임은 공백을 뺀 1~30자다', () => {
  expect(nicknameError('  테스터 ')).toBeUndefined();
  expect(nicknameError('   ')).toBeDefined();
  expect(nicknameError('가'.repeat(30))).toBeUndefined();
  expect(nicknameError('가'.repeat(31))).toBeDefined();
  expect(nicknameError('줄\n바꿈')).toBeDefined();
});
