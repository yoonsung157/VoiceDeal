import { expect, it } from 'vitest';
import { parseNavCommand } from './navCommand';
import { toward } from './navigate';

const go = (text: string, strict = false) => {
  const command = parseNavCommand(text, { strict });
  return command?.kind === 'go' ? command.route : command?.kind ?? null;
};

it('게임 이름과 옮겨 달라는 말로 화면을 고른다(긴 이름 먼저)', () => {
  expect(go('블랙잭 가자')).toBe('blackjack');
  expect(go('바카라 스퀴즈 열어 줘')).toBe('baccarat-squeeze');
  expect(go('바카라로 가')).toBe('baccarat');
  expect(go('얼티밋 홀덤 하자')).toBe('ultimate-holdem');
  expect(go('텍사스 홀덤으로 이동')).toBe('holdem');
  expect(go('비디오 포커 보여줘')).toBe('video-poker');
  expect(go('세븐 포커 가자')).toBe('seven-poker');
  expect(go('드래곤 타이거 스퀴즈 가자')).toBe('dragon-tiger-squeeze');
  expect(go('너구리 경주 가자')).toBe('raccoon-race');
  expect(go('식보 하자')).toBe('sic-bo');
});

it('로비·상점·마이페이지·친구는 이름만 말해도 옮긴다', () => {
  expect(go('로비')).toBe('home');
  expect(go('메인 화면')).toBe('home');
  expect(go('상점')).toBe('shop');
  expect(go('마이페이지 열어')).toBe('my');
  expect(go('친구 목록 보여줘')).toBe('friends');
  expect(go('블랙잭')).toBe('blackjack');
});

it('잔액을 묻는 말은 잔액 명령', () => {
  expect(go('내 잔액 얼마야')).toBe('balance');
  expect(go('칩 얼마 남았어')).toBe('balance');
  expect(go('잔고 알려줘')).toBe('balance');
});

it('게임 화면(strict)에서는 옮겨 달라는 말이 있거나 장소 이름만 말했을 때만 옮긴다', () => {
  expect(go('로비', true)).toBe('home');
  expect(go('로비 가자', true)).toBe('home');
  expect(go('블랙잭에서 히트', true)).toBeNull();
  expect(go('포커 레이즈 천', true)).toBeNull();
  expect(go('내 잔액 얼마야', true)).toBe('balance');
});

it('부정·취소나 모르는 말은 옮기지 않는다', () => {
  expect(go('블랙잭 말고')).toBeNull();
  expect(go('상점 가지마')).toBeNull();
  expect(go('뱅커에 오천')).toBeNull();
  expect(go('')).toBeNull();
  expect(go('오늘 저녁에 바카라 했는데 재밌더라 진짜로')).toBeNull();
});

it('받침에 따라 "로/으로"를 붙인다', () => {
  expect(toward('로비')).toBe('로');
  expect(toward('상점')).toBe('으로');
  expect(toward('세븐 포커')).toBe('로');
  expect(toward('룰렛')).toBe('으로');
  expect(toward('너구리 경주')).toBe('로');
  expect(toward('바카라 (스퀴즈)')).toBe('로');
  expect(toward('텍사스 홀덤')).toBe('으로');
  expect(toward('하이로우')).toBe('로');
});
