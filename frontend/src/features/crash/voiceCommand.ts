import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import { MIN_STAKE, STAKE_UNIT } from './api';

/**
 * 인식 문장에서 얻은 후보.
 * - cashout: "멈춰"·"스톱"·"그만"·"캐시아웃" — 배수가 오르는 동안 지금 배수로 멈춘다.
 * - bet: 금액("천", "5천")을 고치고, start("걸어"·"베팅")면 바로 건다.
 * - cancel: "취소"만 말하면 마감 전 건 베팅을 물린다.
 */
export type CrashVoiceCommand =
  | { kind: 'cashout' }
  | { kind: 'cancel' }
  | { kind: 'bet'; stake: number | null; start: boolean }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호와 금액 버전. */
export interface VoiceTicket { roundId: number; version: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundId !== current.roundId || ticket.version !== current.version;

const CASHOUT = /(멈춰|멈춤|멈추|멈출|스톱|스탑|stop|그만|캐시아웃|캐쉬아웃|내려|내릴게|빼줘|빼)/i;
const CANCEL_ONLY = /^(?:베팅|배팅)?취소(?:해|해줘|할게|요)?$/;
const NEGATION = /(안|않|말고|지마|못)/;
const START = /(걸어|걸게|걸자|걸고|걸어줘|베팅|배팅|시작|가자)/;

export function parseCrashCommand(transcript: string): CrashVoiceCommand {
  const text = transcript.replace(/[\s,.!?~·]/g, (ch) => ch === '.' ? '.' : '').replace(/칩/g, '');
  if (!text) return { kind: 'reject', reason: '알아듣지 못했어요. 다시 말해 주세요.' };
  if (CANCEL_ONLY.test(text)) return { kind: 'cancel' };
  if (/취소/.test(text)) return { kind: 'reject', reason: '“취소”는 다른 말 없이 말해 주세요.' };
  if (CASHOUT.test(text) && !START.test(text)) {
    if (NEGATION.test(text.replace(CASHOUT, ''))) return { kind: 'reject', reason: '“멈추지 마” 같은 말은 실행하지 않아요. 멈추려면 “멈춰”라고만 말해 주세요.' };
    return { kind: 'cashout' };
  }
  const amounts = amountTokens(text).map(parseKoreanNumber);
  if (amounts.length > 1) return { kind: 'reject', reason: '금액은 한 번만 말해 주세요.' };
  const stake = amounts.length ? amounts[0] : null;
  if (stake !== null && (!Number.isFinite(stake) || stake < MIN_STAKE || stake % STAKE_UNIT !== 0)) {
    return { kind: 'reject', reason: '100칩 이상, 100칩 단위로 말해 주세요.' };
  }
  const start = START.test(text);
  if (stake === null && !start) return { kind: 'reject', reason: '알아듣지 못했어요. 예: “천”, “멈춰”.' };
  if (NEGATION.test(text.replace(START, ''))) return { kind: 'reject', reason: '부정하는 말이 섞여 있어 실행하지 않았어요.' };
  // 금액만 말해도 바로 건다(2026-11-04 사용자 지시, 한 자리 게임 전부).
  return { kind: 'bet', stake, start: start || stake !== null };
}
