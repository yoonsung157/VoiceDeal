import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import { MAX_TOTAL, MIN_STAKE, STAKE_UNIT } from './spots';
import type { Spot } from './spots';

/**
 * 인식 문장에서 얻은 후보. 자리에 칩을 올리는 것은 바로 하고(금액이 없으면 고른 칩), 굴리기는 화면에서 한 번 더 확인한다.
 * 한 번에 한 자리만 받는다.
 */
export type VoiceCommand =
  | { kind: 'bet'; spot: Spot | null; stake: number | null; roll: boolean }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호와 베팅 버전. 결과가 늦게 와도 그 사이 바뀐 상태에는 적용하지 않는다. */
export interface VoiceTicket { roundNo: number; version: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundNo !== current.roundNo || ticket.version !== current.version;

// '굴리기 취소'가 굴리기로 실행되지 않게 취소도 부정 표현처럼 거절한다.
const NEGATION = /말고|아니|빼고|지마|안굴|안던|안해|싫어|취소|그만|멈춰/;
const ROLL = /굴려|굴리|던져|롤|시작/;
const DIE_WORDS: Record<string, number> = {
  1: 1, 2: 2, 3: 3, 4: 4, 5: 5, 6: 6, 하나: 1, 일: 1, 둘: 2, 이: 2, 셋: 3, 삼: 3, 넷: 4, 사: 4, 다섯: 5, 오: 5, 여섯: 6, 육: 6,
};
// 주사위 눈 한 개. 앞뒤가 금액('삼백', '이천')이면 눈으로 보지 않는다.
const D = '(하나|다섯|여섯|[1-6일둘이셋삼넷사오육])';
const NOT_AFTER_AMOUNT = '(?<![\\d일이삼사오육칠팔구십백천만])';
const NOT_BEFORE_AMOUNT = '(?![\\d십백천만])';
const die = `${NOT_AFTER_AMOUNT}${D}${NOT_BEFORE_AMOUNT}`;

const PATTERNS: [RegExp, (m: RegExpMatchArray) => Spot | string][] = [
  [/(아무|애니|any)\s*트리플/, () => 'ANY_TRIPLE'],
  [new RegExp(`${die}\\s*트리플|트리플\\s*${die}`), (m) => `TRIPLE_${DIE_WORDS[m[1] ?? m[2]]}`],
  [new RegExp(`${die}\\s*더블|더블\\s*${die}`), (m) => `DOUBLE_${DIE_WORDS[m[1] ?? m[2]]}`],
  [new RegExp(`${NOT_AFTER_AMOUNT}${D}\\s*${D}${NOT_BEFORE_AMOUNT}\\s*조합|조합\\s*${NOT_AFTER_AMOUNT}${D}\\s*${D}${NOT_BEFORE_AMOUNT}`), (m) => {
    const [a, b] = [DIE_WORDS[m[1] ?? m[3]], DIE_WORDS[m[2] ?? m[4]]].sort();
    return a === b ? '같은 숫자 두 개는 조합이 아니에요. 더블로 말해 주세요.' : `PAIR_${a}${b}`;
  }],
  [new RegExp(`(?:숫자|단일|싱글)\\s*${die}`), (m) => `SINGLE_${DIE_WORDS[m[1]]}`],
  [/(?:합계|합|토탈)\s*(\d+|[일이삼사오육칠팔구십]+)/, (m) => {
    const total = parseKoreanNumber(m[1]);
    return total >= 4 && total <= 17 ? `TOTAL_${total}` : '합계는 4~17만 걸 수 있어요.';
  }],
  [/대|빅|big/, () => 'BIG'],
  [/소|스몰|small/, () => 'SMALL'],
  [/홀|odd/, () => 'ODD'],
  [/짝|even/, () => 'EVEN'],
];
const ANY_SPOT_WORD = /트리플|더블|조합|합계|토탈|숫자|싱글|단일|대|빅|소|스몰|홀|짝/;

export function parseSicBoCommand(transcript: string): VoiceCommand {
  let text = transcript.toLowerCase().replace(/[.,!?·~]/g, ' ').replace(/\s+/g, ' ').trim();
  if (NEGATION.test(text.replace(/\s/g, ''))) {
    return { kind: 'reject', reason: '부정·취소 표현이 있어 실행하지 않았어요. 원하는 자리와 금액, 또는 굴리기만 다시 말해 주세요.' };
  }
  const roll = ROLL.test(text.replace(/\s/g, ''));
  text = text.replace(/굴려|굴리\S*|던져|롤|시작/g, ' ');

  let spot: Spot | null = null;
  for (const [pattern, toSpot] of PATTERNS) {
    const match = text.match(pattern);
    if (!match) continue;
    const found = toSpot(match);
    if (!/^[A-Z]/.test(found)) return { kind: 'reject', reason: found };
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
  if (stake !== null && !spot) return { kind: 'reject', reason: '어느 자리에 걸지 함께 말해 주세요. 예: "대 천".' };
  if (!spot && !roll) return { kind: 'reject', reason: '다이사이 명령을 알아듣지 못했어요. 예: "대 천", "합계 십 오백", "굴려".' };
  return { kind: 'bet', spot, stake, roll };
}
