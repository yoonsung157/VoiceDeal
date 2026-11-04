import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import { MIN_STAKE, STAKE_UNIT } from './caves';
import type { Cave } from './caves';

/**
 * 인식 문장에서 얻은 후보. 동굴 고르기와 금액은 바로 바꾸고(금액이 없으면 고른 칩만큼 올림), 시작은 화면에서 한 번 더 확인한다.
 */
export type VoiceCommand =
  | { kind: 'bet'; cave: Cave | null; stake: number | null; start: boolean }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호와 베팅 버전. 결과가 늦게 와도 그 사이 바뀐 상태에는 적용하지 않는다. */
export interface VoiceTicket { roundNo: number; version: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundNo !== current.roundNo || ticket.version !== current.version;

// '시작 취소'가 시작으로 실행되지 않게 취소도 부정 표현처럼 거절한다.
const NEGATION = /말고|아니|빼고|지마|안해|싫어|취소|그만|멈춰/;
const START = /시작|출발|찾기|찾아/;
// '이번 판'의 '이번'을 2번 동굴로 읽지 않게, 한글 숫자는 '번 동굴'·'번째'가 붙을 때만 받는다.
const CAVE_PATTERNS: [RegExp, Cave][] = [
  [/1\s*번(?:\s*째)?|(?:일|한)\s*번\s*(?:째|동굴|굴)|첫\s*(?:번\s*)?째|왼쪽|왼편|좌측|동굴\s*(?:1|일)(?!\d)/, 1],
  [/2\s*번(?:\s*째)?|이\s*번\s*(?:동굴|굴)|두\s*번\s*째|가운데|중간|중앙|동굴\s*(?:2|이)(?![\d천백만])/, 2],
  [/3\s*번(?:\s*째)?|(?:삼|세)\s*번\s*(?:째|동굴|굴)|세\s*번째|오른쪽|오른편|우측|동굴\s*(?:3|삼)(?![\d천백만])/, 3],
];

export function parseRaccoonHuntCommand(transcript: string): VoiceCommand {
  let text = transcript.toLowerCase().replace(/[.,!?·~]/g, ' ').replace(/\s+/g, ' ').trim();
  if (NEGATION.test(text.replace(/\s/g, ''))) {
    return { kind: 'reject', reason: '부정·취소 표현이 있어 실행하지 않았어요. 동굴과 금액, 또는 시작만 다시 말해 주세요.' };
  }
  const start = START.test(text.replace(/\s/g, ''));
  text = text.replace(/시작\S*|출발\S*|찾기|찾아\S*/g, ' ');

  const found = CAVE_PATTERNS.filter(([pattern]) => pattern.test(text));
  if (found.length > 1) return { kind: 'reject', reason: '한 판에 동굴 하나만 고를 수 있어요. 하나만 말해 주세요.' };
  const cave = found[0]?.[1] ?? null;
  if (found[0]) text = text.replace(found[0][0], ' ');
  text = text.replace(/동굴|굴|에|걸고|걸어|칩/g, ' ');

  const amounts = amountTokens(text.replace(/\s/g, ''));
  const stake = amounts.length ? parseKoreanNumber(amounts[0]) : null;
  if (amounts.length > 1 || Number.isNaN(stake)) return { kind: 'reject', reason: '금액이 여러 개이거나 알아듣기 어려워요. 하나만 말해 주세요.' };
  if (stake !== null && (stake < MIN_STAKE || stake % STAKE_UNIT !== 0)) {
    return { kind: 'reject', reason: `${stake.toLocaleString('ko-KR')}칩은 걸 수 없어요. 100칩 이상, 100칩 단위로 말해 주세요.` };
  }
  if (cave === null && stake === null && !start) {
    return { kind: 'reject', reason: '너구리 찾기 명령을 알아듣지 못했어요. 예: "가운데 동굴 천", "3번 오백", "시작".' };
  }
  // 동굴과 금액을 함께 말하면 "시작"이 없어도 바로 찾는다(2026-11-04 사용자 지시, 한 자리 게임 전부).
  return { kind: 'bet', cave, stake, start: start || (cave !== null && stake !== null) };
}
