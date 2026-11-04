import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import { MIN_STAKE, STAKE_UNIT } from './flow';

/**
 * 인식 문장에서 얻은 명령.
 * hold는 남길 자리(0~4)를 그대로 바꾸고, draw가 있으면 바로 바꾸기를 보낸다. 새 판 시작만 화면에서 한 번 더 확인한다.
 */
export type VoiceCommand =
  | { kind: 'hold'; held: number[] | null; draw: boolean }
  | { kind: 'bet'; stake: number | null; start: boolean }
  | { kind: 'clear' }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호·판 버전·금액 선택 버전. 그 사이 하나라도 바뀌면 결과를 적용하지 않는다. */
export interface VoiceTicket { roundNo: number; version: number; stakeVersion: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundNo !== current.roundNo || ticket.version !== current.version || ticket.stakeVersion !== current.stakeVersion;

// "1번", "일번", "첫 번째", "다섯째"처럼 카드 자리를 부르는 말. 숫자 바로 뒤에 "번"이나 "째"가 있어야 자리로 본다.
const SLOT = /([1-5]|일|이|삼|사|오|첫|두|세|네|다섯)(?:번째|번|째)/g;
// "이번엔 다 바꿔"의 "이번"(이번 판)은 2번 카드가 아니다. 뒤에 조사가 붙은 "이번"은 자리를 찾기 전에 지운다.
const THIS_TIME = /이번(?:에는|엔|에|판)/g;
const SLOT_WORDS: Record<string, number> = { 1: 0, 2: 1, 3: 2, 4: 3, 5: 4, 일: 0, 이: 1, 삼: 2, 사: 3, 오: 4, 첫: 0, 두: 1, 세: 2, 네: 3, 다섯: 4 };
const ALL = /전부|다|모두|모든|싹/;
const HOLD = /남겨|남기|남길|홀드|hold|킵|keep|잡아|살려|둬|놔둬|그대로/;
const DRAW = /바꿔|바꾸|바꿀|교체|드로우|draw|버려|버리/;
const START = /시작|딜|deal|카드받|받을래|받기/;
const RELEASE = /풀어|해제/;
const CANCEL = /취소/;
const NEGATION = /말고|아니|빼고|하지마|안해|안할|않|싫어/;

export function parseVoiceCommand(transcript: string): VoiceCommand {
  const text = transcript.toLowerCase().replace(/[\s.,!?·~]/g, '').replace(THIS_TIME, '');
  if (NEGATION.test(text)) return { kind: 'reject', reason: '부정 표현이 있어 실행하지 않았어요. 남길 카드만 다시 말해 주세요.' };

  const slots = [...text.matchAll(SLOT)].map((m) => SLOT_WORDS[m[1]]);
  const rest = text.replace(SLOT, '/');
  const hold = HOLD.test(rest);
  const draw = DRAW.test(rest);
  const all = ALL.test(rest);
  const release = RELEASE.test(rest);

  if (slots.length || hold || draw || release) {
    if (amountTokens(rest).length || START.test(rest)) return { kind: 'reject', reason: '카드 고르기와 베팅을 함께 말했어요. 하나씩 말해 주세요.' };
    if (new Set(slots).size !== slots.length) return { kind: 'reject', reason: '같은 자리를 두 번 말했어요. 남길 자리를 한 번씩만 말해 주세요.' };
    // "다 바꿔"는 하나도 남기지 않고, "다 남겨"는 다섯 장을 모두 남긴다. "풀어"는 고른 것을 모두 푼다.
    if (release || (all && draw && !hold && !slots.length)) return { kind: 'hold', held: [], draw };
    if (all && hold && !slots.length) return { kind: 'hold', held: [0, 1, 2, 3, 4], draw };
    // "2번 바꿔"·"1번 버려"처럼 남기라는 말 없이 바꾸라고만 하면 부른 자리를 바꾸고 나머지를 남긴다.
    if (slots.length && draw && !hold) return { kind: 'hold', held: [0, 1, 2, 3, 4].filter((slot) => !slots.includes(slot)), draw };
    if (slots.length) return { kind: 'hold', held: [...slots].sort((a, b) => a - b), draw };
    if (draw) return { kind: 'hold', held: null, draw: true };
    return { kind: 'reject', reason: '몇 번 카드를 남길지 말해 주세요. 예: "1번 3번 남겨".' };
  }

  const amounts = amountTokens(text);
  const stake = amounts.length ? parseKoreanNumber(amounts[0]) : null;
  const start = START.test(text);
  if (amounts.length > 1 || Number.isNaN(stake)) return { kind: 'reject', reason: '금액이 여러 개이거나 알아듣기 어려워요. 하나만 말해 주세요.' };
  if (CANCEL.test(text)) {
    return stake !== null || start ? { kind: 'reject', reason: '취소와 다른 명령이 함께 있어요. 하나만 말해 주세요.' } : { kind: 'clear' };
  }
  if (stake !== null && (stake < MIN_STAKE || stake % STAKE_UNIT !== 0)) {
    return { kind: 'reject', reason: `${stake.toLocaleString('ko-KR')}칩은 걸 수 없어요. 100칩 이상, 100칩 단위로 말해 주세요.` };
  }
  if (stake === null && !start) return { kind: 'reject', reason: '명령을 알아듣지 못했어요. 예: "천", "1번 3번 남기고 바꿔".' };
  // 금액만 말해도 바로 시작한다(2026-11-04 사용자 지시, 한 자리 게임 전부).
  return { kind: 'bet', stake, start: start || stake !== null };
}
