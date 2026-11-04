import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import type { Action } from './api';
import { MIN_STAKE, STAKE_UNIT } from './flow';

/** 인식 문장에서 얻은 명령. 행동은 바로 보내고, 시작은 화면에서 한 번 더 확인한다. */
export type VoiceCommand =
  | { kind: 'action'; action: Action }
  | { kind: 'bet'; stake: number | null; start: boolean }
  | { kind: 'clear' }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호·판 버전·금액 선택 버전. 그 사이 하나라도 바뀌면 결과를 적용하지 않는다. */
export interface VoiceTicket { roundNo: number; version: number; stakeVersion: number }
export const isStale = (ticket: VoiceTicket, current: VoiceTicket) =>
  ticket.roundNo !== current.roundNo || ticket.version !== current.version || ticket.stakeVersion !== current.stakeVersion;

export const ACTION_LABELS: Record<Action, string> = {
  INSURE: '보험 들기', DECLINE_INSURANCE: '보험 안 들기', HIT: '히트', STAND: '스탠드', DOUBLE: '더블', SPLIT: '스플릿',
};

// '더블'의 '더'를 히트("카드 더")로 다시 세지 않도록 더블을 먼저 찾아 지운다.
const ACTIONS: [RegExp, Action][] = [
  [/더블|두배|double/g, 'DOUBLE'],
  [/스플릿|스플리트|split|나눠|나누|갈라/g, 'SPLIT'],
  [/스탠드|스텐드|스테이|stand|stay|그만|멈춰|스톱|스탑|stop|여기까지/g, 'STAND'],
  [/히트|힛|hit|카드더|한장더|하나더|더줘|더주세요|더받|추가/g, 'HIT'],
];
const INSURANCE = /보험|인슈어런스|insurance/g;
// 보험과 함께 오면 거절 의사로 본다: "보험 안 들어", "보험 들지 마", "보험 패스".
const INSURANCE_NO = /안|않|말|지마|거절|패스|없이|싫|노|no/;
const NEGATION = /말고|아니|빼고|하지마|안해|안할|않|싫어/;
const START = /시작|진행/;
const CANCEL = /취소/;

export function parseVoiceCommand(transcript: string): VoiceCommand {
  let text = transcript.toLowerCase().replace(/[\s.,!?·~]/g, '');
  const actions = new Set<Action>();

  const withoutInsurance = text.replace(INSURANCE, '/');
  if (withoutInsurance !== text) {
    const declined = INSURANCE_NO.test(withoutInsurance);
    actions.add(declined ? 'DECLINE_INSURANCE' : 'INSURE');
    // 거절 표현과 "들다"는 보험 명령의 일부라 지운 뒤 나머지를 본다.
    text = withoutInsurance.replace(/안|않|말|지마|거절|패스|없이|싫|노|no|들어|들기|들게|들래|들고|들지|들|가입|할게|해|요/g, '');
  } else if (NEGATION.test(text)) {
    return { kind: 'reject', reason: '부정 표현이 있어 실행하지 않았어요. 원하는 행동만 다시 말해 주세요.' };
  }

  for (const [pattern, action] of ACTIONS) {
    const rest = text.replace(pattern, '/');
    if (rest !== text) actions.add(action);
    text = rest;
  }
  const amounts = amountTokens(text);
  const start = START.test(text);
  const cancel = CANCEL.test(text);

  if (actions.size > 1) return { kind: 'reject', reason: '행동이 여러 개예요. 하나만 말해 주세요.' };
  if (actions.size === 1) {
    if (amounts.length || start || cancel) return { kind: 'reject', reason: '행동과 베팅을 함께 말했어요. 하나씩 말해 주세요.' };
    return { kind: 'action', action: [...actions][0] };
  }

  const stake = amounts.length ? parseKoreanNumber(amounts[0]) : null;
  if (amounts.length > 1 || Number.isNaN(stake)) return { kind: 'reject', reason: '금액이 여러 개이거나 알아듣기 어려워요. 하나만 말해 주세요.' };
  if (cancel) {
    return stake !== null || start
      ? { kind: 'reject', reason: '취소와 다른 명령이 함께 있어요. 하나만 말해 주세요.' }
      : { kind: 'clear' };
  }
  if (stake !== null && (stake < MIN_STAKE || stake % STAKE_UNIT !== 0)) {
    return { kind: 'reject', reason: `${stake.toLocaleString('ko-KR')}칩은 걸 수 없어요. 100칩 이상, 100칩 단위로 말해 주세요.` };
  }
  if (stake === null && !start) return { kind: 'reject', reason: '명령을 알아듣지 못했어요. 예: "히트", "스탠드", "천".' };
  // 금액만 말해도 바로 시작한다(2026-11-04 사용자 지시, 한 자리 게임 전부).
  return { kind: 'bet', stake, start: start || stake !== null };
}
