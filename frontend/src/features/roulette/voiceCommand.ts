import { parseKoreanNumber } from '../../shared/koreanNumber';
import { STAKE_UNIT } from './board';
import type { Bet } from './api';
import type { OutsideSpot, Spot } from './board';

/** 인식 문장에서 얻은 베팅 후보. 자리와 금액은 바로 판에 놓고, 돌리기는 화면에서 한 번 더 확인한다. */
export type VoiceCommand =
  | { kind: 'bets'; bets: Bet[]; spin: boolean }
  | { kind: 'clear' }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호와 베팅 버전. 결과가 늦게 와도 그 사이 바뀐 상태에는 적용하지 않는다. */
export interface VoiceTicket { roundNo: number; version: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundNo !== current.roundNo || ticket.version !== current.version;

const NEGATION = /말고|아니|빼고|지마|안돌|안해|싫어|그만|멈춰/;
const CLEAR = /취소|지워|초기화|다빼|전부빼/;
const SPIN = /돌려|돌리|굴려|스핀|spin|시작/;
const ORDINAL: Record<string, 1 | 2 | 3> = { '1': 1, 일: 1, 첫: 1, 첫번째: 1, 일번째: 1, '1번째': 1, '2': 2, 이: 2, 두: 2, 두번째: 2, 이번째: 2, '2번째': 2, '3': 3, 삼: 3, 세: 3, 세번째: 3, 삼번째: 3, '3번째': 3 };

// 앞에 나올수록 먼저 맞춘다. 숫자 자리는 "17번"처럼 '번'이 붙어야 금액과 헷갈리지 않는다.
const SPOTS: [RegExp, (m: RegExpExecArray) => Spot | null][] = [
  [/^(빨간색|빨강색|빨강|빨간|레드|red)/, () => 'RED'],
  [/^(검정색|검은색|까만색|검정|검은|까만|블랙|black)/, () => 'BLACK'],
  [/^(홀수|홀|odd)/, () => 'ODD'],
  [/^(짝수|짝|이븐|even)/, () => 'EVEN'],
  [/^(로우|낮은수|낮은쪽|low)/, () => 'LOW'],
  [/^(하이|높은수|높은쪽|high)/, () => 'HIGH'],
  [/^(1번째|2번째|3번째|첫번째|두번째|세번째|일번째|이번째|삼번째|[123일이삼첫두세])(다즌|도즌|dozen)/, (m) => ordinal('DOZEN', m[1])],
  [/^(1번째|2번째|3번째|첫번째|두번째|세번째|일번째|이번째|삼번째|[123일이삼첫두세])(열|컬럼|column)/, (m) => ordinal('COLUMN', m[1])],
  [/^(제로|zero)/, () => '0'],
  [/^(\d{1,2}|[영공일이삼사오육칠팔구십]{1,4})번(?!째)/, (m) => straight(m[1])],
];
const LINK = /^(에다가|에다|에|으로|로|을|를)/;
// "빨강에만 천"의 "만"은 조사다. 최대 베팅이 없어 "만오천"도 금액일 수 있으므로, 띄어쓰기를 지우기 전에
// "에만"·"으로만"처럼 조사에 바로 붙은 "만" 뒤에 금액이 오면 그 "만"만 지운다("빨강에 만오천"은 15,000칩).
const ONLY = /(에|으로|로)만(?=\s*[\d일이삼사오육칠팔구십백천])/g;
const AMOUNT = /^(\d+|[일이삼사오육칠팔구십백천만]+)/;
const FILLER = /^(칩씩|칩|씩|걸고|걸어|걸어줘|하고|그리고|이랑|랑|와|과|또|더|만|해줘|줘|요)/;

function ordinal(kind: 'DOZEN' | 'COLUMN', word: string): Spot {
  return `${kind}_${ORDINAL[word]}` as OutsideSpot;
}
function straight(word: string): Spot | null {
  const n = /^\d+$/.test(word) ? Number(word) : /^[영공]$/.test(word) ? 0 : parseKoreanNumber(word);
  return Number.isInteger(n) && n >= 0 && n <= 36 ? `${n}` as Spot : null;
}
const validAmount = (n: number) => Number.isInteger(n) && n >= STAKE_UNIT && n % STAKE_UNIT === 0;

/** 자리 뒤의 금액. "천삼열"처럼 붙어 있으면 다음 자리 앞까지 맞는 가장 긴 금액을 고른다. */
function readAmount(rest: string): { amount: number; length: number } | null {
  const token = AMOUNT.exec(rest)?.[1];
  if (!token) return null;
  for (let length = token.length; length > 0; length--) {
    const amount = parseKoreanNumber(token.slice(0, length));
    if (validAmount(amount) && /[\d십백천만]/.test(token.slice(0, length))) return { amount, length };
  }
  return { amount: NaN, length: token.length };
}

export function parseRouletteCommand(transcript: string): VoiceCommand {
  const text = transcript.toLowerCase().replace(ONLY, '$1').replace(/[\s.,!?·~]/g, '');
  if (NEGATION.test(text)) return { kind: 'reject', reason: '부정 표현이 있어 실행하지 않았어요. 원하는 자리와 금액만 다시 말해 주세요.' };

  const bets: Bet[] = [];
  let rest = text;
  let skipped = '';
  while (rest) {
    const match = SPOTS.map(([pattern, toSpot]) => { const m = pattern.exec(rest); return m && { m, spot: toSpot(m) }; }).find(Boolean);
    if (!match) {
      const filler = FILLER.exec(rest)?.[0];
      skipped += filler ? '' : rest[0];
      rest = rest.slice(filler ? filler.length : 1);
      continue;
    }
    if (!match.spot) return { kind: 'reject', reason: '숫자는 0~36번까지만 걸 수 있어요.' };
    rest = rest.slice(match.m[0].length);
    rest = rest.slice(LINK.exec(rest)?.[0].length ?? 0);
    const amount = readAmount(rest);
    if (!amount) return { kind: 'reject', reason: `${label(match.spot)}에 걸 금액도 말해 주세요. 예: "빨강에 천".` };
    if (Number.isNaN(amount.amount)) return { kind: 'reject', reason: '금액을 알아듣기 어려워요. 100칩 단위로 말해 주세요.' };
    if (bets.some((bet) => bet.spot === match.spot)) return { kind: 'reject', reason: '같은 자리를 두 번 말했어요. 한 번만 말해 주세요.' };
    bets.push({ spot: match.spot, amount: amount.amount });
    rest = rest.slice(amount.length);
  }

  // 자리에 붙지 못한 금액이 남았으면 어느 자리 금액인지 모르므로 실행하지 않는다.
  if (/[\d백천]/.test(skipped)) return { kind: 'reject', reason: '어느 자리에 걸 금액인지 알아듣기 어려워요. "빨강에 천"처럼 자리 뒤에 금액을 말해 주세요.' };
  const spin = SPIN.test(skipped);
  if (!bets.length && CLEAR.test(skipped)) return { kind: 'clear' };
  if (bets.length && CLEAR.test(skipped)) return { kind: 'reject', reason: '취소와 베팅을 함께 말했어요. 하나만 말해 주세요.' };
  if (!bets.length && !spin) return { kind: 'reject', reason: '룰렛 명령을 알아듣지 못했어요. 예: "빨강에 천", "17번에 오백".' };
  return { kind: 'bets', bets, spin };
}

const label = (spot: Spot) => ({ RED: '빨강', BLACK: '검정', ODD: '홀', EVEN: '짝', LOW: '1~18', HIGH: '19~36' } as Record<string, string>)[spot]
  ?? (spot.startsWith('DOZEN') ? `${spot.at(-1)}다즌` : spot.startsWith('COLUMN') ? `${spot.at(-1)}열` : `${spot}번`);
