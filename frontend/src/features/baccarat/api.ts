// 백엔드 게임 API(README "개발용 게임 API") 클라이언트. dev 프로필의 X-Dev-User-Id로 사용자를 식별한다.
export type Side = 'PLAYER' | 'BANKER' | 'TIE';
export type Outcome = 'WIN' | 'LOSE' | 'PUSH';
export interface Card { suit: string; rank: string }
export interface RoundResult {
  requestId: string; roundId: number; roundNo: number; target: Side; stake: number;
  playerCards: Card[]; bankerCards: Card[]; playerScore: number; bankerScore: number;
  winner: Side; outcome: Outcome; payout: number; balanceAfter: number;
}
export interface TableState { balance: number; lastRoundNo: number }
export interface DevUser { userId: number; nickname: string; balance: number }
export interface StartRequest { requestId: string; target: Side; stake: number; expectedRoundNo: number }

/** 서버가 code로 거절한 요청. 처리되지 않았음이 확실하다. */
export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) { super(message); }
}
/** 네트워크 오류·타임아웃·5xx. 서버에서 처리됐는지 알 수 없다. */
export class UncertainError extends Error {}

const SIDES = ['PLAYER', 'BANKER', 'TIE'];
const OUTCOMES = ['WIN', 'LOSE', 'PUSH'];
const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null;
const isNumber = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);
const isCards = (v: unknown) => Array.isArray(v) && v.length >= 2 && v.length <= 3
  && v.every((c) => isObject(c) && typeof c.suit === 'string' && typeof c.rank === 'string');

export function isRoundResult(v: unknown): v is RoundResult {
  return isObject(v) && typeof v.requestId === 'string' && isNumber(v.roundId) && isNumber(v.roundNo)
    && SIDES.includes(v.target as string) && isNumber(v.stake) && isCards(v.playerCards) && isCards(v.bankerCards)
    && isNumber(v.playerScore) && isNumber(v.bankerScore) && SIDES.includes(v.winner as string)
    && OUTCOMES.includes(v.outcome as string) && isNumber(v.payout) && isNumber(v.balanceAfter);
}

async function call<T>(path: string, init: RequestInit, check: (body: unknown) => body is T, userId?: number): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body) headers.set('Content-Type', 'application/json');
  if (userId !== undefined) headers.set('X-Dev-User-Id', String(userId));
  let response: Response;
  try {
    response = await fetch(path, { ...init, headers });
  } catch (error) {
    throw new UncertainError(error instanceof Error ? error.message : '네트워크 오류');
  }
  if (response.status >= 500) throw new UncertainError(`서버 오류 ${response.status}`);
  const body: unknown = await response.json().catch(() => undefined);
  if (!response.ok) {
    const code = isObject(body) && typeof body.code === 'string' ? body.code : 'HTTP_' + response.status;
    const message = isObject(body) && typeof body.message === 'string' ? body.message : '요청을 처리하지 못했어요.';
    throw new ApiError(response.status, code, message);
  }
  if (!check(body)) throw new UncertainError('예상하지 않은 응답');
  return body;
}

const json = (method: string, body: unknown, signal?: AbortSignal): RequestInit => ({ method, body: JSON.stringify(body), signal });

export const createDevUser = (nickname: string) => call('/api/dev/users', json('POST', { nickname }),
  (b): b is DevUser => isObject(b) && isNumber(b.userId) && typeof b.nickname === 'string' && isNumber(b.balance));

export const getState = (userId: number, signal?: AbortSignal) => call('/api/baccarat/state', { signal },
  (b): b is TableState => isObject(b) && isNumber(b.balance) && isNumber(b.lastRoundNo), userId);

export const startRound = (userId: number, request: StartRequest, signal?: AbortSignal) =>
  call('/api/baccarat/rounds', json('POST', request, signal), isRoundResult, userId);

export const getBalance = (userId: number, signal?: AbortSignal) => call('/api/chips/balance', { signal },
  (b): b is { balance: number } => isObject(b) && isNumber(b.balance), userId);

export const topUp =(userId: number, requestId: string) => call('/api/chips/top-up', json('POST', { requestId }),
  (b): b is { balanceAfter: number } => isObject(b) && isNumber(b.balanceAfter), userId);

/** 처리된 요청의 저장된 결과. 아직 처리되지 않았으면 null. */
export async function lookupRound(userId: number, requestId: string): Promise<RoundResult | null> {
  try {
    const found = await call(`/api/requests/${requestId}`, {},
      (b): b is { response: unknown } => isObject(b) && 'response' in b, userId);
    if (!isRoundResult(found.response)) throw new UncertainError('예상하지 않은 응답');
    return found.response;
  } catch (error) {
    if (error instanceof ApiError && error.code === 'REQUEST_NOT_FOUND') return null;
    throw error;
  }
}
