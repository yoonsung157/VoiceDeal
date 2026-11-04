import { expect, it } from 'vitest';
import { isStale, parseRaccoonHuntCommand } from './voiceCommand';

const bet = (cave: number | null, stake: number | null, start = false) => ({ kind: 'bet', cave, stake, start });

it('동굴을 위치·번호로 알아듣고 금액과 시작을 함께 읽는다', () => {
  expect(parseRaccoonHuntCommand('가운데 동굴 천')).toEqual(bet(2, 1000, true));
  expect(parseRaccoonHuntCommand('3번 오백')).toEqual(bet(3, 500, true));
  expect(parseRaccoonHuntCommand('왼쪽')).toEqual(bet(1, null));
  expect(parseRaccoonHuntCommand('첫 번째 동굴 백 걸고 시작')).toEqual(bet(1, 100, true));
  expect(parseRaccoonHuntCommand('세 번째 동굴에 이천')).toEqual(bet(3, 2000, true));
  expect(parseRaccoonHuntCommand('오른쪽 동굴 만 칩')).toEqual(bet(3, 10_000, true));
  expect(parseRaccoonHuntCommand('삼번 동굴')).toEqual(bet(3, null));
  expect(parseRaccoonHuntCommand('시작')).toEqual(bet(null, null, true));
  expect(parseRaccoonHuntCommand('천')).toEqual(bet(null, 1000));
});

it('금액의 숫자를 동굴 번호로 오해하지 않는다', () => {
  expect(parseRaccoonHuntCommand('가운데 이천')).toEqual(bet(2, 2000, true));
  expect(parseRaccoonHuntCommand('왼쪽 삼백')).toEqual(bet(1, 300, true));
});

it('동굴 두 개, 부정·취소, 걸 수 없는 금액, 모르는 말은 거절한다', () => {
  expect(parseRaccoonHuntCommand('왼쪽 오른쪽 천')).toMatchObject({ kind: 'reject' });
  expect(parseRaccoonHuntCommand('가운데 말고 시작')).toMatchObject({ kind: 'reject' });
  expect(parseRaccoonHuntCommand('시작 취소')).toMatchObject({ kind: 'reject' });
  expect(parseRaccoonHuntCommand('가운데 오십')).toMatchObject({ kind: 'reject' });
  expect(parseRaccoonHuntCommand('가운데 2,050')).toMatchObject({ kind: 'reject' });
  // 최대 베팅이 없어 이만은 걸 수 있다.
  expect(parseRaccoonHuntCommand('가운데 이만')).toMatchObject({ kind: 'bet', stake: 20_000 });
  expect(parseRaccoonHuntCommand('안녕하세요')).toMatchObject({ kind: 'reject' });
});

it('말하는 동안 판이나 베팅이 바뀌면 오래된 결과로 본다', () => {
  expect(isStale({ roundNo: 1, version: 2 }, { roundNo: 1, version: 2 })).toBe(false);
  expect(isStale({ roundNo: 1, version: 2 }, { roundNo: 2, version: 2 })).toBe(true);
  expect(isStale({ roundNo: 1, version: 2 }, { roundNo: 1, version: 3 })).toBe(true);
});
