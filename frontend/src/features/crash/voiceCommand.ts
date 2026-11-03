import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import { MIN_AUTO, MIN_STAKE, STAKE_UNIT } from './api';

/**
 * 인식 문장에서 얻은 후보.
 * - cashout: "멈춰"·"스톱"·"그만"·"캐시아웃" — 배수가 오르는 동안 지금 배수로 멈춘다.
 * - bet: 금액("천", "5천")과 자동 멈춤("2배", "이 점 오 배", "자동 꺼")을 고치고, start("걸어"·"베팅")면 바로 건다.
 *   auto가 undefined면 자동 멈춤을 바꾸지 않고, null이면 끈다.
 * - cancel: "취소"만 말하면 마감 전 건 베팅을 물린다.
 */
export type CrashVoiceCommand =
  | { kind: 'cashout' }
  | { kind: 'cancel' }
  | { kind: 'bet'; stake: number | null; auto: number | null | undefined; start: boolean }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호와 금액 버전. */
export interface VoiceTicket { roundId: number; version: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundId !== current.roundId || ticket.version !== current.version;

const CASHOUT = /(멈춰|멈춤|멈추|멈출|스톱|스탑|stop|그만|캐시아웃|캐쉬아웃|내려|내릴게|빼줘|빼)/i;
const CANCEL_ONLY = /^(?:베팅|배팅)?취소(?:해|해줘|할게|요)?$/;
const NEGATION = /(안|않|말고|지마|못)/;
const START = /(걸어|걸게|걸자|걸고|걸어줘|베팅|배팅|시작|가자)/;
const AUTO_OFF = /자동(?:멈춤)?(?:을|은)?(?:꺼|끄|해제|없이|안|빼)/;
// "두 배", "2.5배", "이점오배", "십배". 천 이상은 배수로 보지 않는다(100배까지).
const NATIVE: Record<string, number> = { 두: 2, 세: 3, 네: 4, 다섯: 5, 여섯: 6, 일곱: 7, 여덟: 8, 아홉: 9, 열: 10 };
const DECIMAL_DIGITS: Record<string, string> = { 공: '0', 영: '0', 일: '1', 이: '2', 삼: '3', 사: '4', 오: '5', 육: '6', 칠: '7', 팔: '8', 구: '9' };
const MULTIPLIER = /(\d+(?:\.\d{1,2})?|[일이삼사오육칠팔구십백]+(?:점[공영일이삼사오육칠팔구]{1,2})?|다섯|여섯|일곱|여덟|아홉|두|세|네|열)배/;

function parseMultiplier(token: string): number {
  if (/^\d/.test(token)) return Number(token);
  if (token in NATIVE) return NATIVE[token];
  const [whole, fraction] = token.split('점');
  const base = parseKoreanNumber(whole);
  if (!fraction) return base;
  const digits = [...fraction].map((ch) => DECIMAL_DIGITS[ch]).join('');
  return Number(`${base}.${digits}`);
}

export function parseCrashCommand(transcript: string): CrashVoiceCommand {
  const text = transcript.replace(/[\s,.!?~·]/g, (ch) => ch === '.' ? '.' : '').replace(/칩/g, '');
  if (!text) return { kind: 'reject', reason: '알아듣지 못했어요. 다시 말해 주세요.' };
  if (CANCEL_ONLY.test(text)) return { kind: 'cancel' };
  if (/취소/.test(text)) return { kind: 'reject', reason: '“취소”는 다른 말 없이 말해 주세요.' };
  // "배팅"·"베팅"의 "배"를 배수로 읽지 않게 먼저 뺀다.
  const words = text.replace(/[베배]팅/g, ' 걸어 ');
  if (CASHOUT.test(words) && !START.test(words) && !/자동/.test(words)) {
    if (NEGATION.test(words.replace(CASHOUT, ''))) return { kind: 'reject', reason: '“멈추지 마” 같은 말은 실행하지 않아요. 멈추려면 “멈춰”라고만 말해 주세요.' };
    return { kind: 'cashout' };
  }
  let auto: number | null | undefined;
  let rest = words;
  if (AUTO_OFF.test(words)) { auto = null; rest = words.replace(AUTO_OFF, ' '); }
  const m = MULTIPLIER.exec(rest);
  if (m) {
    const value = parseMultiplier(m[1]);
    if (!Number.isFinite(value) || value < MIN_AUTO || value > 100) return { kind: 'reject', reason: '자동 멈춤은 1.01~100배 사이로 말해 주세요.' };
    auto = Math.round(value * 100) / 100;
    rest = rest.replace(m[0], ' ');
  }
  const amounts = amountTokens(rest).map(parseKoreanNumber);
  if (amounts.length > 1) return { kind: 'reject', reason: '금액은 한 번만 말해 주세요.' };
  const stake = amounts.length ? amounts[0] : null;
  if (stake !== null && (!Number.isFinite(stake) || stake < MIN_STAKE || stake % STAKE_UNIT !== 0)) {
    return { kind: 'reject', reason: '100칩 이상, 100칩 단위로 말해 주세요.' };
  }
  const start = START.test(rest);
  if (stake === null && auto === undefined && !start) return { kind: 'reject', reason: '알아듣지 못했어요. 예: “천 걸어”, “2배 자동”, “멈춰”.' };
  if (NEGATION.test(rest.replace(START, ''))) return { kind: 'reject', reason: '부정하는 말이 섞여 있어 실행하지 않았어요.' };
  return { kind: 'bet', stake, auto, start };
}
