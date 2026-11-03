import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import { MAX_TOTAL, MIN_STAKE, STAKE_UNIT } from './spots';
import type { Spot } from './spots';

/**
 * 인식 문장에서 얻은 후보. 자리에 칩을 올리는 것은 바로 하고(금액이 없으면 고른 칩), start("걸어"·"베팅"·"시작")면
 * 골라 둔 자리 전부를 이번 판에 건다(공유 테이블은 베팅 시간 안에 보내면 바로 걸린다). "취소"만 말하면 건 베팅을 물린다.
 * 한 번에 한 자리만 받는다(다이사이 음성 베팅과 같은 방식).
 */
export type VoiceCommand =
  | { kind: 'bet'; spot: Spot | null; stake: number | null; start: boolean }
  | { kind: 'cancel' }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호와 베팅 버전. 결과가 늦게 와도 그 사이 바뀐 상태에는 적용하지 않는다. */
export interface VoiceTicket { roundNo: number; version: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundNo !== current.roundNo || ticket.version !== current.version;

// "취소"만 말하면 취소 명령이다. 다른 말과 섞인 취소('시작 취소')는 실행하지 않게 부정 표현처럼 거절한다.
const CANCEL_ONLY = /^(?:베팅|배팅)?취소(?:해|해줘|할게|요)?$/;
const NEGATION = /말고|아니|빼고|지마|안해|싫어|취소|그만|멈춰/;
const START = /시작|딜|뒤집|열어|오픈|걸어|걸게|베팅|배팅/;
// '타이거'에 '타이'가 들어 있으므로 같은 무늬 타이 → 타이거 → 타이 순서로 찾는다.
const PATTERNS: [RegExp, Spot][] = [
  [/(?:같은\s*)?무늬\s*타이|(?:수티드|suited)(?:\s*(?:타이|tie))?/, 'SUITED_TIE'],
  [/타이거|호랑이|tiger/, 'TIGER'],
  [/드래곤|드래건|용|dragon/, 'DRAGON'],
  [/타이(?!거)|무승부|tie/, 'TIE'],
];
const ANY_SPOT_WORD = /드래곤|드래건|용|타이|호랑이|무승부|수티드|무늬/;

export function parseDragonTigerCommand(transcript: string): VoiceCommand {
  let text = transcript.toLowerCase().replace(/[.,!?·~]/g, ' ').replace(/\s+/g, ' ').trim();
  if (CANCEL_ONLY.test(text.replace(/\s/g, ''))) return { kind: 'cancel' };
  if (NEGATION.test(text.replace(/\s/g, ''))) {
    return { kind: 'reject', reason: '부정·취소 표현이 있어 실행하지 않았어요. 원하는 자리와 금액, 또는 시작만 다시 말해 주세요.' };
  }
  const start = START.test(text.replace(/\s/g, ''));
  text = text.replace(/시작\S*|딜|뒤집\S*|열어|오픈|걸어\S*|걸게\S*|베팅|배팅/g, ' ');

  let spot: Spot | null = null;
  for (const [pattern, found] of PATTERNS) {
    const match = text.match(pattern);
    if (!match) continue;
    spot = found;
    text = text.replace(match[0], ' ');
    break;
  }
  if (spot && ANY_SPOT_WORD.test(text)) return { kind: 'reject', reason: '한 번에 한 자리만 말해 주세요.' };

  const amounts = amountTokens(text.replace(/\s/g, ''));
  const stake = amounts.length ? parseKoreanNumber(amounts[0]) : null;
  if (amounts.length > 1 || Number.isNaN(stake)) return { kind: 'reject', reason: '금액이 여러 개이거나 알아듣기 어려워요. 하나만 말해 주세요.' };
  if (stake !== null && (stake < MIN_STAKE || stake > MAX_TOTAL || stake % STAKE_UNIT !== 0)) {
    return { kind: 'reject', reason: `${stake.toLocaleString('ko-KR')}칩은 걸 수 없어요. 100칩 단위, 한 판 합계 10,000칩까지예요.` };
  }
  if (stake !== null && !spot) return { kind: 'reject', reason: '어느 자리에 걸지 함께 말해 주세요. 예: "드래곤 천".' };
  if (!spot && !start) return { kind: 'reject', reason: '드래곤 타이거 명령을 알아듣지 못했어요. 예: "드래곤 천", "타이 백", "걸어", "취소".' };
  return { kind: 'bet', spot, stake, start };
}
