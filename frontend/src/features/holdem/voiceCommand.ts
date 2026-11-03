import { amountTokens, parseKoreanNumber } from '../../shared/koreanNumber';
import type { Action, RoomView } from './api';
import { ACTION_LABELS, clampRaise, myPlayer, raisePresets } from './flow';
import type { PotPreset } from './flow';

/**
 * 인식 문장에서 얻은 명령. 레이즈는 "레이즈 오백"(이번 라운드 총액 500)이나 팟 비율("삼분의 일", "하프", "삼분의 이", "팟", "더블 팟")로 말한다.
 * 버튼과 같은 요청을 바로 보낸다(세븐 포커 음성과 같은 방식).
 */
export type VoiceCommand =
  | { kind: 'action'; action: Exclude<Action, 'RAISE'> }
  | { kind: 'raise'; to: number | null; preset: PotPreset | null }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호·판 버전. 판이 없으면 null. */
export interface VoiceTicket { roundNo: number; version: number }
export const voiceTicket = (room: RoomView | null): VoiceTicket | null =>
  room?.hand ? { roundNo: room.hand.roundNo, version: room.hand.version } : null;

const NEGATION = /말고|아니|빼고|하지마|안해|안할|않|싫어/;
const WORDS: [RegExp, VoiceCommand['kind'] | Exclude<Action, 'RAISE'>][] = [
  [/올인|올인할게|allin|다걸어|전부걸어/, 'ALL_IN'],
  [/폴드|fold|다이(?!아)|죽어|죽을게|접어|접을게/, 'FOLD'],
  [/체크|첵|check/, 'CHECK'],
  [/콜|call|받아|받을게|따라가/, 'CALL'],
];
const RAISE = /레이즈|raise|올려|베팅|벳|bet/;
// 팟 비율 이름. 앞에서부터 처음 맞는 것을 쓴다. "팟"은 금액 뒤에 보므로 "더블 팟"을 여기 둔다. 숫자가 든 말("3분의1")은 금액보다 먼저 본다.
const FRACTIONS: [RegExp, PotPreset][] = [
  [/더블팟|2배팟|두배팟|이배팟|투팟|팟두배|팟2배|doublepot/, '2배 팟'],
  [/삼분의이|3분의2/, '⅔ 팟'],
  [/삼분의일|3분의1/, '⅓ 팟'],
  [/하프|반팟|절반|이분의일|2분의1|half/, '½ 팟'],
];
const POT = /팟|풀|pot/;

export function parseHoldemCommand(transcript: string): VoiceCommand {
  const text = transcript.toLowerCase().replace(/[\s.,!?·~]/g, '');
  if (NEGATION.test(text)) return { kind: 'reject', reason: '부정 표현이 있어 실행하지 않았어요. 원하는 행동만 다시 말해 주세요.' };
  const found = WORDS.filter(([pattern]) => pattern.test(text)).map(([, action]) => action as Exclude<Action, 'RAISE'>);
  const fraction = FRACTIONS.find(([pattern]) => pattern.test(text))?.[1] ?? null;
  const raise = RAISE.test(text) || fraction !== null || POT.test(text);
  if (found.length + (raise ? 1 : 0) > 1) return { kind: 'reject', reason: '행동이 여러 개예요. 하나만 말해 주세요.' };
  if (found.length === 1) return { kind: 'action', action: found[0] };
  if (raise) {
    if (fraction) return { kind: 'raise', to: null, preset: fraction };
    const amounts = amountTokens(text);
    if (amounts.length > 1) return { kind: 'reject', reason: '금액이 여러 개예요. 하나만 말해 주세요.' };
    if (amounts.length === 1) {
      const to = parseKoreanNumber(amounts[0]);
      if (Number.isNaN(to)) return { kind: 'reject', reason: '금액을 알아듣지 못했어요. 예: "레이즈 오백".' };
      return { kind: 'raise', to, preset: null };
    }
    if (POT.test(text)) return { kind: 'raise', to: null, preset: '팟' };
    return { kind: 'raise', to: null, preset: null };
  }
  return { kind: 'reject', reason: '명령을 알아듣지 못했어요. 예: "콜", "체크", "레이즈 오백", "하프", "삼분의 일", "올인", "폴드".' };
}

export type VoiceDecision =
  | { kind: 'play'; action: Action; amount?: number; message: string }
  | { kind: 'reject'; message: string };

/** 해석한 명령을 지금 방 상태에 적용해도 되는지 정한다. 말하는 동안 판 버전이 바뀌면 버리고, 서버가 허락한 행동만 보낸다. */
export function decideVoice(command: VoiceCommand, ticket: VoiceTicket | null, room: RoomView | null): VoiceDecision {
  if (command.kind === 'reject') return { kind: 'reject', message: command.reason };
  const hand = room?.hand ?? null;
  const me = room ? myPlayer(room) : null;
  if (!hand || !me || !ticket || hand.phase === 'SETTLED') return { kind: 'reject', message: '진행 중인 내 판이 없어 적용하지 않았어요.' };
  if (ticket.roundNo !== hand.roundNo || ticket.version !== hand.version) {
    return { kind: 'reject', message: '말하는 동안 판이 바뀌어 적용하지 않았어요. 다시 말해 주세요.' };
  }
  if (hand.actorSeatNo !== me.seatNo) return { kind: 'reject', message: '내 차례가 아니에요.' };
  if (command.kind === 'action') {
    const label = ACTION_LABELS[command.action];
    if (hand.myActions[command.action] === undefined) return { kind: 'reject', message: `${label}: 지금은 할 수 없는 행동이에요.` };
    return { kind: 'play', action: command.action, message: `${label} 요청을 보냈어요.` };
  }
  if (hand.myActions.RAISE === undefined) return { kind: 'reject', message: '지금은 레이즈할 수 없어요. 올인이나 콜을 말해 주세요.' };
  const preset = command.preset && raisePresets(hand, me).find((p) => p.label === command.preset);
  const wanted = command.to ?? (preset ? preset.to : hand.minRaiseTo ?? 0);
  if (command.preset && !preset) return { kind: 'reject', message: `${command.preset} 레이즈는 지금 범위를 벗어나요. 금액이나 올인을 말해 주세요.` };
  const to = clampRaise(hand, wanted);
  if (to === null) return { kind: 'reject', message: '남은 칩 전부를 걸려면 "올인"이라고 말해 주세요.' };
  if (command.to !== null && to !== command.to) {
    return { kind: 'reject', message: `레이즈는 ${hand.minRaiseTo!.toLocaleString('ko-KR')}칩 이상, 50칩 단위로 말해 주세요.` };
  }
  return { kind: 'play', action: 'RAISE', amount: to, message: `${to.toLocaleString('ko-KR')}칩까지 레이즈 요청을 보냈어요.` };
}
