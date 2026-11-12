// 게임들이 함께 쓰는 백엔드 API 호출. 사용자는 로그인 세션 쿠키로 식별한다(Spring Security, README "로그인·회원").
import { recordClientError } from '../errorLog';
import { playSound } from '../sound/engine';
import { noteServerTrouble } from './serverBack';

export interface Card { suit: string; rank: string }

/** 서버가 code로 거절한 요청. 처리되지 않았음이 확실하다. */
export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) { super(message); }
}
/** 네트워크 오류·타임아웃·5xx. 서버에서 처리됐는지 알 수 없다. */
export class UncertainError extends Error {}

export const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null;
export const isNumber = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);
export const isCard = (v: unknown): v is Card => isObject(v) && typeof v.suit === 'string' && typeof v.rank === 'string';

// 서버는 매 응답에 XSRF-TOKEN 쿠키를 둔다. 상태를 바꾸는 요청은 그 값을 헤더로 돌려보내야 한다.
function csrfToken(): string | undefined {
  const cookies = typeof document === 'undefined' ? '' : document.cookie;
  const entry = cookies.split('; ').find((cookie) => cookie.startsWith('XSRF-TOKEN='));
  return entry ? decodeURIComponent(entry.slice('XSRF-TOKEN='.length)) : undefined;
}

function send(path: string, init: RequestInit): Promise<Response> {
  const headers = new Headers(init.headers);
  if (init.body) headers.set('Content-Type', 'application/json');
  const method = (init.method ?? 'GET').toUpperCase();
  const token = method === 'GET' ? undefined : csrfToken();
  if (token) headers.set('X-XSRF-TOKEN', token);
  return fetch(path, { ...init, headers, credentials: 'same-origin' });
}

export async function call<T>(path: string, init: RequestInit, check: (body: unknown) => body is T): Promise<T> {
  let response: Response;
  try {
    response = await send(path, init);
    // CSRF 쿠키가 없거나 오래돼 거절(403)되면 처리되지 않은 것이 확실하다. GET으로 새 토큰을 받고 한 번만 다시 보낸다.
    if (response.status === 403 && (init.method ?? 'GET').toUpperCase() !== 'GET') {
      await fetch('/api/health', { credentials: 'same-origin', signal: init.signal });
      response = await send(path, init);
    }
  } catch (error) {
    if (!(error instanceof DOMException && error.name === 'AbortError')) { recordClientError(`API 연결 실패 ${path}`); noteServerTrouble(); }
    throw new UncertainError(error instanceof Error ? error.message : '네트워크 오류');
  }
  if (response.status >= 500) { recordClientError(`API ${response.status} ${path}`); noteServerTrouble(); throw new UncertainError(`서버 오류 ${response.status}`); }
  const body: unknown = await response.json().catch(() => undefined);
  if (!response.ok) {
    const code = isObject(body) && typeof body.code === 'string' ? body.code : 'HTTP_' + response.status;
    const message = isObject(body) && typeof body.message === 'string' ? body.message : '요청을 처리하지 못했어요.';
    // 로그인 전 401은 흔한 일이라 남기지 않는다.
    if (response.status !== 401) recordClientError(`API ${response.status} ${code} ${path}`);
    if (response.status !== 401 && (init.method ?? 'GET').toUpperCase() !== 'GET' && !path.startsWith('/api/admin') && !path.startsWith(CHAT_PATH)) playSound('rejected');
    throw new ApiError(response.status, code, message);
  }
  if (!check(body)) { recordClientError(`API 응답 모양 다름 ${path}`); throw new UncertainError('예상하지 않은 응답'); }
  // 게임·충전·세븐 포커 재조회 뒤에는 잔액이 바뀌었을 수 있어 상단 잔액이 다시 읽게 알린다. 채팅은 칩과 관계없어 뺀다.
  if (path !== BALANCE_PATH && !path.startsWith(CHAT_PATH) && typeof window !== 'undefined'
    && balanceMayHaveChanged((init.method ?? 'GET').toUpperCase(), body)) window.dispatchEvent(new Event(CHIPS_CHANGED));
  return body;
}

let lastSeenBalance: number | undefined;
/**
 * 상단 잔액을 다시 읽을지. 상태를 바꾸는 요청은 늘 읽는다. 조회(GET)는 응답에 잔액이 들어 있으면 지난번과 다를 때만 읽는다.
 * 예전에는 공유 테이블·포커 화면이 알림마다 다시 조회할 때마다 잔액도 다시 읽어 요청이 두 배가 됐다(2026-11-11 점검 ㉑).
 * 잔액이 없는 조회는 예전처럼 읽는다(서버가 판을 정산해 바뀐 잔액을 놓치지 않게).
 */
export function balanceMayHaveChanged(method: string, body: unknown): boolean {
  const balance = isObject(body) && isNumber(body.balance) ? body.balance : undefined;
  if (method !== 'GET' || balance === undefined) { if (balance !== undefined) lastSeenBalance = balance; return true; }
  if (balance === lastSeenBalance) return false;
  lastSeenBalance = balance;
  return true;
}

let chipHolds = 0;
/** 상단 잔액 갱신을 미루는 중인지. 미루는 동안 받은 갱신 신호는 무시하고, 풀릴 때 한 번 다시 읽는다. */
export const chipsHeld = () => chipHolds > 0;
/**
 * 화면 연출(바카라 카드 공개 등)이 끝날 때까지 상단 잔액이 결과를 미리 보여 주지 않게 갱신을 미룬다.
 * 돌려준 함수를 부르면 풀린다. 여러 번 불러도 한 번만 풀린다.
 */
export function holdChips(): () => void {
  chipHolds++;
  let released = false;
  return () => {
    if (released) return;
    released = true;
    chipHolds--;
    if (!chipHolds && typeof window !== 'undefined') window.dispatchEvent(new Event(CHIPS_CHANGED));
  };
}

/** 서버 응답을 받은 뒤 잔액이 바뀌었을 수 있음을 알리는 window 이벤트 이름. */
export const CHIPS_CHANGED = 'voicedeal:chips-changed';
const BALANCE_PATH = '/api/chips/balance';
const CHAT_PATH = '/api/chat';

export const json = (method: string, body: unknown, signal?: AbortSignal): RequestInit => ({ method, body: JSON.stringify(body), signal });

export const getBalance = (signal?: AbortSignal) => call(BALANCE_PATH, { signal },
  (b): b is { balance: number } => isObject(b) && isNumber(b.balance));

/** remainingToday: 이번 충전 뒤 오늘(한국 시간) 남은 무료 충전 횟수. 하루 4번까지다. */
export const topUp = (requestId: string) => call('/api/chips/top-up', json('POST', { requestId }),
  (b): b is { balanceAfter: number; remainingToday?: number } => isObject(b) && isNumber(b.balanceAfter));
/** 상단 잔액의 충전 버튼으로 충전했을 때 게임 화면이 자기 잔액을 맞추도록 알리는 window 이벤트(detail: 충전 뒤 잔액). */
export const TOPPED_UP = 'voicedeal:topped-up';
export const announceToppedUp = (balance: number) => {
  if (typeof window !== 'undefined') window.dispatchEvent(new CustomEvent<number>(TOPPED_UP, { detail: balance }));
};
/** 충전 소식을 듣는다. 돌려준 함수를 부르면 그만 듣는다(useEffect 정리 함수로 쓴다). */
export function onToppedUp(listener: (balance: number) => void): () => void {
  const handle = (event: Event) => { const balance = (event as CustomEvent<number>).detail; if (typeof balance === 'number') listener(balance); };
  window.addEventListener(TOPPED_UP, handle);
  return () => window.removeEventListener(TOPPED_UP, handle);
}
/** 충전 성공 안내. 남은 횟수를 함께 알려 준다. */
export const chargedText = (result: { remainingToday?: number }) => typeof result.remainingToday === 'number'
  ? `10,000칩을 충전했어요. 오늘 무료 충전 ${result.remainingToday}번 남았어요.` : '10,000칩을 충전했어요.';

/** 처리된 요청의 저장된 응답을 check로 검사해 돌려준다. 아직 처리되지 않았으면 null. */
export async function lookupRequest<T>(requestId: string, check: (body: unknown) => body is T): Promise<T | null> {
  try {
    const found = await call(`/api/requests/${requestId}`, {},
      (b): b is { response: unknown } => isObject(b) && 'response' in b);
    if (!check(found.response)) throw new UncertainError('예상하지 않은 응답');
    return found.response;
  } catch (error) {
    if (error instanceof ApiError && error.code === 'REQUEST_NOT_FOUND') return null;
    throw error;
  }
}
