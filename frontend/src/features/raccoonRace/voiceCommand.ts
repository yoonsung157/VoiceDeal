import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import { MIN_STAKE, STAKE_UNIT } from './api';
import type { Lane } from './api';

/**
 * 인식 문장에서 얻은 후보.
 * - bet: 너구리("1번", "두 번째", "밤톨", "갈색")와 금액("천")을 고치고, start("걸어"·"베팅")면 바로 건다.
 * - cancel: "취소"만 말하면 마감 전 건 베팅을 물린다.
 */
export type RaceVoiceCommand =
  | { kind: 'cancel' }
  | { kind: 'bet'; lane: Lane | null; stake: number | null; start: boolean }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호와 고른 너구리·금액 버전. */
export interface VoiceTicket { roundId: number; version: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundId !== current.roundId || ticket.version !== current.version;

const CANCEL_ONLY = /^(?:베팅|배팅)?취소(?:해|해줘|할게|요)?$/;
const NEGATION = /(안|않|말고|지마|못)/;
const START = /(걸어|걸게|걸자|걸고|걸어줘|베팅|배팅|시작|가자)/;
// 너구리를 가리키는 말. 번호 말은 "번"이 붙어야 금액("일천", "삼백")과 헷갈리지 않는다. "이번"은 "이번 판"과 헷갈려 받지 않는다.
const LANE_WORDS: { lane: Lane; pattern: RegExp }[] = [
  { lane: 1, pattern: /(1번|일번|첫번째|첫째|한번째|하나번|밤톨|갈색)/ },
  { lane: 2, pattern: /(2번|두번째|둘째|둘번|잿빛|회색)/ },
  { lane: 3, pattern: /(3번|삼번|세번째|셋째|셋번|단풍|빨강|빨간|빨간색)/ },
];

export function parseRaceCommand(transcript: string): RaceVoiceCommand {
  const text = transcript.replace(/[\s,.!?~·]/g, '').replace(/칩/g, '').replace(/너구리/g, '');
  if (!text) return { kind: 'reject', reason: '알아듣지 못했어요. 다시 말해 주세요.' };
  if (CANCEL_ONLY.test(text)) return { kind: 'cancel' };
  if (/취소/.test(text)) return { kind: 'reject', reason: '“취소”는 다른 말 없이 말해 주세요.' };
  const lanes = LANE_WORDS.filter(({ pattern }) => pattern.test(text));
  if (lanes.length > 1) return { kind: 'reject', reason: '너구리는 한 마리만 골라 주세요.' };
  const lane = lanes.length ? lanes[0].lane : null;
  const rest = lanes.length ? text.replace(lanes[0].pattern, '') : text;
  const amounts = amountTokens(rest).map(parseKoreanNumber);
  if (amounts.length > 1) return { kind: 'reject', reason: '금액은 한 번만 말해 주세요.' };
  const stake = amounts.length ? amounts[0] : null;
  if (stake !== null && (!Number.isFinite(stake) || stake < MIN_STAKE || stake % STAKE_UNIT !== 0)) {
    return { kind: 'reject', reason: '100칩 이상, 100칩 단위로 말해 주세요.' };
  }
  const start = START.test(rest);
  if (lane === null && stake === null && !start) return { kind: 'reject', reason: '알아듣지 못했어요. 예: “1번 천 걸어”, “단풍 오백”.' };
  if (NEGATION.test(rest.replace(START, ''))) return { kind: 'reject', reason: '부정하는 말이 섞여 있어 실행하지 않았어요.' };
  // 너구리와 금액을 함께 말하면 "걸어"가 없어도 바로 건다(2026-11-04 사용자 지시, 한 자리 게임 전부).
  return { kind: 'bet', lane, stake, start: start || (lane !== null && stake !== null) };
}
