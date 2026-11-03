import { describe, expect, it } from 'vitest';
import { isStale, parseRouletteCommand } from './voiceCommand';

describe('parseRouletteCommand', () => {
  it.each([
    ['빨강에 천', [['RED', 1000]], false],
    ['검정 오백 칩', [['BLACK', 500]], false],
    ['17번에 오백', [['17', 500]], false],
    ['십칠번에 500칩', [['17', 500]], false],
    ['0번에 백', [['0', 100]], false],
    ['제로에 이백', [['0', 200]], false],
    ['삼십육번 천', [['36', 1000]], false],
    ['빨강 천 칩 걸고 3열에 오백', [['RED', 1000], ['COLUMN_3', 500]], false],
    ['홀수에 이천 그리고 짝에 천', [['ODD', 2000], ['EVEN', 1000]], false],
    ['첫 번째 다즌에 천 걸고 시작', [['DOZEN_1', 1000]], true],
    ['2다즌 오백 3다즌 오백', [['DOZEN_2', 500], ['DOZEN_3', 500]], false],
    ['로우에 만 칩', [['LOW', 10_000]], false],
    ['하이 1,500 돌려', [['HIGH', 1500]], true],
    ['빨강에 천삼열에 오백', [['RED', 1000], ['COLUMN_3', 500]], false],
    ['빨강에 500 3열에 500', [['RED', 500], ['COLUMN_3', 500]], false],
    ['스핀', [], true],
    ['돌려 줘', [], true],
  ])('%s', (text, bets, spin) => {
    expect(parseRouletteCommand(text)).toEqual({ kind: 'bets', bets: bets.map(([spot, amount]) => ({ spot, amount })), spin });
  });

  it.each(['베팅 취소', '다 지워', '초기화'])('%s → 판 비우기', (text) => {
    expect(parseRouletteCommand(text)).toEqual({ kind: 'clear' });
  });

  it.each([
    ['빨강 말고 검정에 천', '부정'],
    ['돌리지 마', '부정'],
    ['빨강에', '금액도 말해'],
    ['17번', '금액도 말해'],
    ['37번에 백', '0~36번'],
    ['빨강에 50', '알아듣기 어려워요'],
    ['빨강에 2만', '알아듣기 어려워요'],
    ['빨강에 천 빨강에 오백', '두 번'],
    ['빨강에 천 취소', '하나만'],
    ['안녕하세요', '알아듣지 못했어요'],
    ['', '알아듣지 못했어요'],
  ])('%s → 거부(%s)', (text, reason) => {
    const command = parseRouletteCommand(text);
    expect(command.kind).toBe('reject');
    if (command.kind === 'reject') expect(command.reason).toContain(reason);
  });
});

it('말하는 동안 판 번호나 베팅이 바뀌면 낡은 결과다', () => {
  expect(isStale({ roundNo: 1, version: 2 }, { roundNo: 1, version: 2 })).toBe(false);
  expect(isStale({ roundNo: 1, version: 2 }, { roundNo: 2, version: 2 })).toBe(true);
  expect(isStale({ roundNo: 1, version: 2 }, { roundNo: 1, version: 3 })).toBe(true);
});

it('"에만"의 만은 금액으로 읽지 않는다', () => {
  expect(parseRouletteCommand('빨강에만 천')).toEqual({ kind: 'bets', bets: [{ spot: 'RED', amount: 1000 }], spin: false });
  expect(parseRouletteCommand('17번에만 오백 걸고 돌려')).toEqual({ kind: 'bets', bets: [{ spot: '17', amount: 500 }], spin: true });
  expect(parseRouletteCommand('빨강에 만')).toEqual({ kind: 'bets', bets: [{ spot: 'RED', amount: 10000 }], spin: false });
  expect(parseRouletteCommand('빨강에 만 칩')).toEqual({ kind: 'bets', bets: [{ spot: 'RED', amount: 10000 }], spin: false });
  // 최대 베팅이 없어 "만오천"은 15,000칩이다(조사 "에"와 "만" 사이를 띄운 경우).
  expect(parseRouletteCommand('빨강에 만오천')).toEqual({ kind: 'bets', bets: [{ spot: 'RED', amount: 15000 }], spin: false });
  expect(parseRouletteCommand('빨강에 오만')).toEqual({ kind: 'bets', bets: [{ spot: 'RED', amount: 50000 }], spin: false });
});

it('자리에 붙지 않은 금액이 남으면 실행하지 않는다', () => {
  expect(parseRouletteCommand('천 칩 빨강에 오백').kind).toBe('reject');
});
