// 게임들이 함께 쓰는 백엔드 API(README "개발용 게임 API") 호출. dev 프로필의 X-Dev-User-Id로 사용자를 식별한다.
export interface Card { suit: string; rank: string }
export interface DevUser { userId: number; nickname: string; balance: number }

/** 서버가 code로 거절한 요청. 처리되지 않았음이 확실하다. */
export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) { super(message); }
}
/** 네트워크 오류·타임아웃·5xx. 서버에서 처리됐는지 알 수 없다. */
export class UncertainError extends Error {}

export const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null;
export const isNumber = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);
export const isCard = (v: unknown): v is Card => isObject(v) && typeof v.suit === 'string' && typeof v.rank === 'string';

export async function call<T>(path: string, init: RequestInit, check: (body: unknown) => body is T, userId?: number): Promise<T> {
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

export const json = (method: string, body: unknown, signal?: AbortSignal): RequestInit => ({ method, body: JSON.stringify(body), signal });

export const createDevUser = (nickname: string) => call('/api/dev/users', json('POST', { nickname }),
  (b): b is DevUser => isObject(b) && isNumber(b.userId) && typeof b.nickname === 'string' && isNumber(b.balance));

export const getBalance = (userId: number, signal?: AbortSignal) => call('/api/chips/balance', { signal },
  (b): b is { balance: number } => isObject(b) && isNumber(b.balance), userId);

export const topUp = (userId: number, requestId: string) => call('/api/chips/top-up', json('POST', { requestId }),
  (b): b is { balanceAfter: number } => isObject(b) && isNumber(b.balanceAfter), userId);

/** 처리된 요청의 저장된 응답을 check로 검사해 돌려준다. 아직 처리되지 않았으면 null. */
export async function lookupRequest<T>(userId: number, requestId: string, check: (body: unknown) => body is T): Promise<T | null> {
  try {
    const found = await call(`/api/requests/${requestId}`, {},
      (b): b is { response: unknown } => isObject(b) && 'response' in b, userId);
    if (!check(found.response)) throw new UncertainError('예상하지 않은 응답');
    return found.response;
  } catch (error) {
    if (error instanceof ApiError && error.code === 'REQUEST_NOT_FOUND') return null;
    throw error;
  }
}
