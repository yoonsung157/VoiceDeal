import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import { isValidStake } from './paytable';

/** 인식 문장에서 얻은 스핀 후보. 금액은 바로 정하고, 스핀은 화면에서 한 번 더 확인한다. */
export type VoiceCommand =
  | { kind: 'spin'; stake: number | null; spin: boolean }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 스핀 번호와 금액 버전. 결과가 늦게 와도 그 사이 바뀐 상태에는 적용하지 않는다. */
export interface VoiceTicket { roundNo: number; version: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundNo !== current.roundNo || ticket.version !== current.version;

// '스핀 취소'가 스핀으로 실행되지 않게 취소도 부정 표현처럼 거절한다.
const NEGATION = /말고|아니|빼고|지마|안돌|안해|싫어|취소|그만|멈춰/;
const SPIN = /스핀|돌려|돌리|당겨|레버|spin|시작/;

export function parseSpinCommand(transcript: string): VoiceCommand {
  const text = transcript.toLowerCase().replace(/[\s.,!?·~]/g, '');
  if (NEGATION.test(text)) return { kind: 'reject', reason: '부정·취소 표현이 있어 실행하지 않았어요. 원하는 금액이나 스핀만 다시 말해 주세요.' };

  const amounts = amountTokens(text);
  const stake = amounts.length ? parseKoreanNumber(amounts[0]) : null;
  if (amounts.length > 1 || Number.isNaN(stake)) return { kind: 'reject', reason: '금액이 여러 개이거나 알아듣기 어려워요. 하나만 말해 주세요.' };
  if (stake !== null && !isValidStake(stake)) {
    return { kind: 'reject', reason: `${stake.toLocaleString('ko-KR')}칩은 걸 수 없어요. 100칩 이상, 100칩 단위로 말해 주세요.` };
  }
  const spin = SPIN.test(text);
  if (stake === null && !spin) return { kind: 'reject', reason: '슬롯 명령을 알아듣지 못했어요. 예: "천 스핀".' };
  // 금액만 말해도 바로 돌린다(2026-11-04 사용자 지시, 한 자리 게임 전부).
  return { kind: 'spin', stake, spin: spin || stake !== null };
}
