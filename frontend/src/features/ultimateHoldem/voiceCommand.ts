import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import { STAKE_UNIT } from './rules';
import type { Action } from './rules';

/**
 * 인식 문장에서 얻은 명령. 판 중 행동(플레이·체크·폴드)은 바로 보내고, 금액은 바로 바꾸며, 새 판 시작만 화면에서 한 번 더 확인한다.
 * 배수는 "4배", "네 배", "세 배 플레이"처럼 말하고, 리버에서 "플레이"만 말하면 1배다.
 */
export type VoiceCommand =
  | { kind: 'act'; action: Action | 'PLAY' }
  | { kind: 'bet'; spot: 'ANTE' | 'TRIPS'; stake: number; start: boolean }
  | { kind: 'start' }
  | { kind: 'clear' }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호·판 버전·금액 선택 버전. 그 사이 하나라도 바뀌면 결과를 적용하지 않는다. */
export interface VoiceTicket { roundNo: number; version: number; stakeVersion: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundNo !== current.roundNo || ticket.version !== current.version || ticket.stakeVersion !== current.stakeVersion;

const NEGATION = /말고|아니|빼고|하지마|안해|안할|않|싫어/;
const MULTIPLE: [RegExp, Action][] = [
  [/(4|사|네)배/, 'PLAY_4X'], [/(3|삼|세)배/, 'PLAY_3X'], [/(2|이|두)배/, 'PLAY_2X'], [/(1|일|한)배/, 'PLAY_1X'],
];
const PLAY = /플레이|레이즈|베팅해|콜/;
const CHECK = /체크|패스|넘겨|기다/;
const FOLD = /폴드|죽어|다이|포기/;
const START = /시작|딜|deal|카드받|받을래|받기/;
const CANCEL = /취소|초기화/;
const TRIPS = /트립스|트립|사이드/;
const ANTE = /앤티|안티|엔티/;

export function parseUltimateCommand(transcript: string): VoiceCommand {
  const text = transcript.toLowerCase().replace(/[\s.,!?·~]/g, '');
  if (NEGATION.test(text)) return { kind: 'reject', reason: '부정 표현이 있어 실행하지 않았어요. 원하는 행동만 다시 말해 주세요.' };

  const multiple = MULTIPLE.find(([pattern]) => pattern.test(text));
  const actions = [multiple || PLAY.test(text) ? 'play' : null, CHECK.test(text) ? 'check' : null, FOLD.test(text) ? 'fold' : null]
    .filter(Boolean);
  if (actions.length > 1) return { kind: 'reject', reason: '행동을 하나만 말해 주세요. 예: "4배", "체크", "폴드".' };
  if (actions.length === 1) {
    // 판 도중 "앤티 오백 베팅해"처럼 금액·베팅 자리를 함께 말하면 어떤 행동인지 확실하지 않으므로 바로 실행하지 않는다.
    const rest = multiple ? text.replace(multiple[0], '') : text;
    if (amountTokens(rest).length || ANTE.test(text) || TRIPS.test(text)) {
      return { kind: 'reject', reason: '행동과 금액을 함께 말했어요. 판 도중에는 "4배", "체크", "폴드"처럼 행동만 말해 주세요.' };
    }
    if (multiple) return { kind: 'act', action: multiple[1] };
    if (actions[0] === 'check') return { kind: 'act', action: 'CHECK' };
    if (actions[0] === 'fold') return { kind: 'act', action: 'FOLD' };
    return { kind: 'act', action: 'PLAY' };
  }

  const amounts = amountTokens(text);
  const stake = amounts.length ? parseKoreanNumber(amounts[0]) : null;
  const start = START.test(text);
  if (amounts.length > 1 || Number.isNaN(stake)) return { kind: 'reject', reason: '금액이 여러 개이거나 알아듣기 어려워요. 하나만 말해 주세요.' };
  if (CANCEL.test(text)) {
    return stake !== null || start ? { kind: 'reject', reason: '취소와 다른 명령이 함께 있어요. 하나만 말해 주세요.' } : { kind: 'clear' };
  }
  if (stake !== null) {
    const spot = TRIPS.test(text) ? 'TRIPS' : 'ANTE';
    if (stake < STAKE_UNIT || stake % STAKE_UNIT !== 0) {
      return { kind: 'reject', reason: `${spot === 'TRIPS' ? '트립스' : '앤티'}는 100칩 이상, 100칩 단위로 말해 주세요.` };
    }
    // 앤티 금액만 말해도 바로 시작한다(2026-11-04 사용자 지시, 한 자리 게임 전부). 트립스는 곁들이는 베팅이라 걸기만 한다(트립스 먼저 말하고 앤티를 말하면 시작).
    return { kind: 'bet', spot, stake, start: start || spot === 'ANTE' };
  }
  if (ANTE.test(text) || TRIPS.test(text)) return { kind: 'reject', reason: '금액을 함께 말해 주세요. 예: "앤티 오백", "트립스 백".' };
  if (start) return { kind: 'start' };
  return { kind: 'reject', reason: '명령을 알아듣지 못했어요. 예: "앤티 오백", "4배", "체크", "폴드".' };
}
