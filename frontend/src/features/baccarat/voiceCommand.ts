import type { Side } from './api';
import { EMPTY_BET, MAX_STAKE, MIN_STAKE, STAKE_UNIT } from './betting';
import type { BetSelection } from './betting';

/** 인식 문장에서 얻은 베팅 후보. 칩은 바꾸지 않으며 시작은 화면에서 한 번 더 확인한다. */
export type VoiceCommand =
  | { kind: 'bet'; target: Side | null; stake: number | null; start: boolean }
  | { kind: 'clear' }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호와 선택 버전. 결과가 늦게 와도 그 사이 바뀐 상태에는 적용하지 않는다. */
export interface VoiceTicket { roundNo: number; version: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundNo !== current.roundNo || ticket.version !== current.version;

// 긴 표기를 먼저 둬서 '플레이어'가 '플레이'로 한 번 더 세지지 않게 한다.
const TARGETS: [RegExp, Side][] = [
  [/플레이어|플레이|player/g, 'PLAYER'],
  [/뱅커|뱅크|banker/g, 'BANKER'],
  [/타이|무승부|tie/g, 'TIE'],
];
const NEGATION = /말고|아니|빼고|하지마|안걸|안해|싫어/;
const START = /시작|진행/;
const CANCEL = /취소/;
const DIGITS: Record<string, number> = { 일: 1, 이: 2, 삼: 3, 사: 4, 오: 5, 육: 6, 칠: 7, 팔: 8, 구: 9 };
const UNITS: Record<string, number> = { 십: 10, 백: 100, 천: 1000 };

/**
 * '천오백', '3천', '1만', '2500' 같은 표기를 숫자로 바꾼다.
 * '오백천'처럼 단위가 커지거나 '오삼'처럼 숫자가 이어지면 말을 고친 것일 수 있어 NaN을 돌려준다.
 */
export function parseKoreanNumber(token: string): number {
  let total = 0;
  let section = 0;
  let num: number | null = null;
  let lastUnit = Infinity;
  for (const part of token.match(/\d+|./g) ?? []) {
    const digit = /^\d+$/.test(part) ? Number(part) : DIGITS[part];
    if (digit !== undefined) {
      if (num !== null || digit >= lastUnit) return NaN;
      num = digit;
    } else if (part in UNITS) {
      if (UNITS[part] >= lastUnit) return NaN;
      section += (num ?? 1) * UNITS[part]; num = null; lastUnit = UNITS[part];
    } else if (part === '만') {
      if (total) return NaN;
      total = (section + (num ?? 0) || 1) * 10_000; section = 0; num = null; lastUnit = Infinity;
    }
  }
  return total + section + (num ?? 0);
}

export function parseBetCommand(transcript: string): VoiceCommand {
  let text = transcript.toLowerCase().replace(/[\s.,!?·~]/g, '');
  if (NEGATION.test(text)) return { kind: 'reject', reason: '부정 표현이 있어 실행하지 않았어요. 원하는 베팅만 다시 말해 주세요.' };

  const sides = new Set<Side>();
  for (const [pattern, side] of TARGETS) {
    // '플레이어'의 '이'를 숫자 2로 읽지 않도록 대상 이름을 지운 뒤 금액을 찾는다.
    const rest = text.replace(pattern, '/');
    if (rest !== text) sides.add(side);
    text = rest;
  }
  if (sides.size > 1) return { kind: 'reject', reason: '베팅 대상이 여러 개예요. 하나만 말해 주세요.' };

  // 단위(십·백·천·만)나 아라비아 숫자가 있는 덩어리만 금액으로 본다. '오'처럼 한 글자만 있으면 다른 말일 수 있다.
  const amounts = (text.match(/[\d일이삼사오육칠팔구십백천만]+/g) ?? []).filter((token) => /[\d십백천만]/.test(token));
  const stake = amounts.length ? parseKoreanNumber(amounts[0]) : null;
  if (amounts.length > 1 || Number.isNaN(stake)) return { kind: 'reject', reason: '금액이 여러 개이거나 알아듣기 어려워요. 하나만 말해 주세요.' };
  const start = START.test(text);

  if (CANCEL.test(text)) {
    return sides.size || stake !== null || start
      ? { kind: 'reject', reason: '취소와 다른 명령이 함께 있어요. 하나만 말해 주세요.' }
      : { kind: 'clear' };
  }
  if (stake !== null && (stake < MIN_STAKE || stake > MAX_STAKE || stake % STAKE_UNIT !== 0)) {
    return { kind: 'reject', reason: `${stake.toLocaleString('ko-KR')}칩은 걸 수 없어요. 100~10,000칩, 100칩 단위로 말해 주세요.` };
  }
  if (!sides.size && stake === null && !start) return { kind: 'reject', reason: '베팅 명령을 알아듣지 못했어요. 예: "뱅커에 오백 칩".' };
  return { kind: 'bet', target: [...sides][0] ?? null, stake, start };
}

/** 말한 대상·금액만 바꾸고 말하지 않은 값은 그대로 둔다. 금액은 더하지 않고 말한 값으로 정한다. */
export function applyCommand(bet: BetSelection, command: VoiceCommand): BetSelection {
  if (command.kind === 'clear') return EMPTY_BET;
  if (command.kind === 'reject') return bet;
  return { target: command.target ?? bet.target, stake: command.stake ?? bet.stake };
}
