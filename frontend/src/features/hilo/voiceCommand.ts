import type { Action, Declaration, RoomView } from './api';
import { ACTION_LABELS, DECLARE_LABELS, myPlayer } from './flow';

/** 인식 문장에서 얻은 명령. 초이스 카드 번호는 처음 받은 4장 기준 0부터다. */
export type VoiceCommand =
  | { kind: 'action'; action: Action }
  | { kind: 'choice'; discard: number; open: number }
  | { kind: 'declare'; declaration: Declaration }
  | { kind: 'reject'; reason: string };

/** 말하기 시작한 순간의 판 번호·판 버전. 판이 없으면 null. */
export interface VoiceTicket { roundNo: number; version: number }
export const voiceTicket = (room: RoomView | null): VoiceTicket | null =>
  room?.hand ? { roundNo: room.hand.roundNo, version: room.hand.version } : null;

// 앞쪽부터 찾아 지운다. '다이아'(무늬)는 다이로 세지 않는다.
const ACTIONS: [RegExp, Action][] = [
  [/따당|따땅|따단|ddadang/g, 'DDADANG'],
  [/쿼터|쿼타|quarter/g, 'QUARTER'],
  [/하프|half/g, 'HALF'],
  [/풀|full/g, 'FULL'],
  [/삥|뼁|빙|bbing/g, 'BBING'],
  [/체크|첵|check/g, 'CHECK'],
  [/콜|call|받아|받을게|받고|받겠/g, 'CALL'],
  [/다이(?!아)|die|죽어|죽을게|죽겠|폴드|fold|접어|접을게|접겠/g, 'DIE'],
];
const NEGATION = /말고|아니|빼고|하지마|안해|안할|않|싫어/;

// "첫 번째", "첫째", "1번", "1번째" 같은 카드 순서와 버리기·공개 동사. 문장 순서대로 짝짓는다.
const CHOICE_TOKEN = /(첫|두|세|네|[1-4])번째|(첫|둘|셋|넷)째|([1-4])번|(버[리려릴린림])|(공개|오픈|open|보여|펼쳐)/g;
const ORDINAL: Record<string, number> = { 첫: 1, 두: 2, 둘: 2, 세: 3, 셋: 3, 네: 4, 넷: 4 };

type Slot = 'discard' | 'open';

function parseChoice(text: string): VoiceCommand | null {
  const tokens = [...text.matchAll(CHOICE_TOKEN)];
  if (!tokens.length) return null;
  const picked: Partial<Record<Slot, number>> = {};
  let number: number | null = null;
  let verb: Slot | null = null;
  const fail = { kind: 'reject', reason: '초이스를 알아듣지 못했어요. 예: "첫 번째 버리고 세 번째 공개".' } as const;
  const bind = (slot: Slot, n: number) => {
    if (picked[slot] !== undefined) return false;
    picked[slot] = n;
    return true;
  };
  for (const [, a, b, c, discardVerb, openVerb] of tokens) {
    const word = a ?? b ?? c;
    if (word) {
      const n = ORDINAL[word] ?? Number(word);
      if (verb) { if (!bind(verb, n)) return fail; verb = null; }
      else if (number !== null) return fail;
      else number = n;
    } else {
      const slot: Slot = discardVerb ? 'discard' : 'open';
      if (number !== null) { if (!bind(slot, number)) return fail; number = null; }
      else if (verb) return fail;
      else verb = slot;
    }
  }
  if (number !== null || verb !== null || picked.discard === undefined || picked.open === undefined) return fail;
  if (picked.discard === picked.open) return { kind: 'reject', reason: '버릴 카드와 공개할 카드는 서로 달라야 해요.' };
  return { kind: 'choice', discard: picked.discard - 1, open: picked.open - 1 };
}

export function parseVoiceCommand(transcript: string): VoiceCommand {
  let text = transcript.toLowerCase().replace(/[\s.,!?·~]/g, '');
  if (NEGATION.test(text)) return { kind: 'reject', reason: '부정 표현이 있어 실행하지 않았어요. 원하는 것만 다시 말해 주세요.' };

  const actions = new Set<Action>();
  for (const [pattern, action] of ACTIONS) {
    const rest = text.replace(pattern, '/');
    if (rest !== text) actions.add(action);
    text = rest;
  }
  // 선언은 베팅 행동과 겹치지 않는 낱말(하이·로우·스윙)만 쓴다.
  const declares: [RegExp, Declaration][] = [[/스윙|swing|양방향|둘다/, 'SWING'], [/로우|low/, 'LOW'], [/하이(?!프)|high/, 'HIGH']];
  const found = declares.filter(([pattern]) => pattern.test(text)).map(([, d]) => d);
  if (found.length) {
    if (found.length > 1 || actions.size) return { kind: 'reject', reason: '선언은 하이·로우·스윙 중 하나만 말해 주세요.' };
    return { kind: 'declare', declaration: found[0] };
  }
  const choice = parseChoice(text);
  if (choice && actions.size) return { kind: 'reject', reason: '행동과 초이스를 함께 말했어요. 하나씩 말해 주세요.' };
  if (choice) return choice;
  if (actions.size > 1) return { kind: 'reject', reason: '행동이 여러 개예요. 하나만 말해 주세요.' };
  if (actions.size === 1) return { kind: 'action', action: [...actions][0] };
  return { kind: 'reject', reason: '명령을 알아듣지 못했어요. 예: "콜", "하프", "다이", "첫 번째 버리고 세 번째 공개".' };
}

export type VoiceDecision =
  | { kind: 'play'; action: Action; message: string }
  | { kind: 'pick'; discard: number; open: number; message: string }
  | { kind: 'declare'; declaration: Declaration; message: string }
  | { kind: 'reject'; message: string };

/**
 * 해석한 명령을 지금 방 상태에 적용해도 되는지 정한다. 행동은 말하는 동안 판 버전이 바뀌면 버리고,
 * 서버가 허락한 행동(myActions)만 보낸다. 초이스는 다른 사람이 고를 때도 버전이 오르므로 같은 판인지만 본다.
 */
export function decideVoice(command: VoiceCommand, ticket: VoiceTicket | null, room: RoomView | null): VoiceDecision {
  if (command.kind === 'reject') return { kind: 'reject', message: command.reason };
  const hand = room?.hand ?? null;
  const me = room ? myPlayer(room) : null;
  if (!hand || !me || !ticket || hand.phase === 'SETTLED') return { kind: 'reject', message: '진행 중인 내 판이 없어 적용하지 않았어요.' };
  if (ticket.roundNo !== hand.roundNo) return { kind: 'reject', message: '말하는 동안 판이 바뀌어 적용하지 않았어요.' };

  if (command.kind === 'declare') {
    const label = DECLARE_LABELS[command.declaration];
    if (hand.phase !== 'DECLARE' || me.folded || me.declared) return { kind: 'reject', message: `${label}: 지금은 선언할 수 없어요.` };
    if (command.declaration !== 'HIGH' && !me.lowName) return { kind: 'reject', message: `${label}: 숫자가 다른 카드 5장이 없어 하이만 선언할 수 있어요.` };
    return { kind: 'declare', declaration: command.declaration, message: `${label} 선언을 보냈어요.` };
  }
  if (command.kind === 'choice') {
    if (hand.phase !== 'CHOICE' || me.chosen || me.downCards.length !== 4) return { kind: 'reject', message: '지금은 초이스를 할 수 없어요.' };
    return { kind: 'pick', discard: command.discard, open: command.open, message: `${command.discard + 1}번째 버리고 ${command.open + 1}번째 공개를 보냈어요.` };
  }
  const label = ACTION_LABELS[command.action];
  if (ticket.version !== hand.version) return { kind: 'reject', message: '말하는 동안 판이 바뀌어 적용하지 않았어요. 다시 말해 주세요.' };
  if (hand.phase !== 'BETTING' || hand.actorSeatNo !== me.seatNo) return { kind: 'reject', message: `${label}: 내 차례가 아니에요.` };
  if (hand.myActions[command.action] === undefined) return { kind: 'reject', message: `${label}: 지금은 할 수 없는 행동이에요.` };
  return { kind: 'play', action: command.action, message: `${label} 요청을 보냈어요.` };
}
