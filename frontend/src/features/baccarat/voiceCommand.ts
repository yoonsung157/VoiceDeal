import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import type { Side } from './api';
import { EMPTY_BET, MIN_STAKE, STAKE_UNIT } from './betting';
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
  // 짧은 "타이"는 "카이"·"파이"로 받아 적히곤 한다(2026-11-02 실제 마이크 시험). 바카라에 비슷한 말이 없어 타이로 읽는다.
  [/타이|카이|파이|무승부|tie/g, 'TIE'],
];
const NEGATION = /말고|아니|빼고|하지마|안걸|안해|싫어/;
const START = /시작|진행/;
const CANCEL = /취소/;
export function parseBetCommand(transcript: string): VoiceCommand {
  // "뱅커에"가 "뱅커의"로 받아 적히곤 해서(2026-11-04 실제 마이크 시험) 대상 뒤의 '의'는 '에'로 읽는다.
  let text = transcript.toLowerCase().replace(/[\s.,!?·~]/g, '').replace(/(플레이어|플레이|뱅커|뱅크|타이|카이|파이)의/g, '$1에');
  if (NEGATION.test(text)) return { kind: 'reject', reason: '부정 표현이 있어 실행하지 않았어요. 원하는 베팅만 다시 말해 주세요.' };

  const sides = new Set<Side>();
  for (const [pattern, side] of TARGETS) {
    // '플레이어'의 '이'를 숫자 2로 읽지 않도록 대상 이름을 지운 뒤 금액을 찾는다.
    const rest = text.replace(pattern, '/');
    if (rest !== text) sides.add(side);
    text = rest;
  }
  if (sides.size > 1) return { kind: 'reject', reason: '베팅 대상이 여러 개예요. 하나만 말해 주세요.' };

  const amounts = amountTokens(text);
  const stake = amounts.length ? parseKoreanNumber(amounts[0]) : null;
  if (amounts.length > 1 || Number.isNaN(stake)) return { kind: 'reject', reason: '금액이 여러 개이거나 알아듣기 어려워요. 하나만 말해 주세요.' };
  const start = START.test(text);

  if (CANCEL.test(text)) {
    return sides.size || stake !== null || start
      ? { kind: 'reject', reason: '취소와 다른 명령이 함께 있어요. 하나만 말해 주세요.' }
      : { kind: 'clear' };
  }
  if (stake !== null && (stake < MIN_STAKE || stake % STAKE_UNIT !== 0)) {
    return { kind: 'reject', reason: `${stake.toLocaleString('ko-KR')}칩은 걸 수 없어요. 100칩 이상, 100칩 단위로 말해 주세요.` };
  }
  if (!sides.size && stake === null && !start) return { kind: 'reject', reason: '베팅 명령을 알아듣지 못했어요. 예: "뱅커에 오백".' };
  // 자리와 금액을 함께 말하면 "시작"이 없어도 바로 시작한다(2026-11-04 사용자 지시 "뱅커에 오천 이렇게만 말해도 바로 되게").
  return { kind: 'bet', target: [...sides][0] ?? null, stake, start: start || (sides.size === 1 && stake !== null) };
}

/** 말한 대상·금액만 바꾸고 말하지 않은 값은 그대로 둔다. 금액은 더하지 않고 말한 값으로 정한다. */
export function applyCommand(bet: BetSelection, command: VoiceCommand): BetSelection {
  if (command.kind === 'clear') return EMPTY_BET;
  if (command.kind === 'reject') return bet;
  return { target: command.target ?? bet.target, stake: command.stake ?? bet.stake };
}
