import { afterEach, expect, it, vi } from 'vitest';
import { ApiError, CHIPS_CHANGED, UncertainError, balanceMayHaveChanged, call, chargedText, chipsHeld, getBalance, holdChips, isObject, json, topUp } from './client';

it('조회는 응답 잔액이 지난번과 다를 때만 상단 잔액을 다시 읽게 하고, 상태를 바꾸는 요청은 늘 읽게 한다', () => {
  // 2026-11-11 점검 ㉑: 공유 테이블·포커가 알림마다 조회할 때마다 잔액도 다시 읽던 것.
  expect(balanceMayHaveChanged('GET', { balance: 5000 })).toBe(true);
  expect(balanceMayHaveChanged('GET', { balance: 5000 })).toBe(false);
  expect(balanceMayHaveChanged('GET', { balance: 4000 })).toBe(true);
  expect(balanceMayHaveChanged('POST', { balance: 4000 })).toBe(true);
  expect(balanceMayHaveChanged('GET', { roundId: 3 })).toBe(true);
  expect(balanceMayHaveChanged('GET', { balance: 4000 })).toBe(false);
});

const reply = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });
const anything = (b: unknown): b is unknown => isObject(b);

afterEach(() => vi.unstubAllGlobals());

it('상태를 바꾸는 요청은 쿠키의 CSRF 토큰을 헤더로 보내고 세션 쿠키를 함께 보낸다', async () => {
  vi.stubGlobal('document', { cookie: 'other=1; XSRF-TOKEN=a%2Bb' });
  const fetch = vi.fn().mockResolvedValue(reply({ balanceAfter: 10_050 }));
  vi.stubGlobal('fetch', fetch);
  await topUp('r-1');
  const [path, init] = fetch.mock.calls[0] as [string, RequestInit];
  expect(path).toBe('/api/chips/top-up');
  expect(new Headers(init.headers).get('X-XSRF-TOKEN')).toBe('a+b');
  expect(new Headers(init.headers).get('Content-Type')).toBe('application/json');
  expect(init.credentials).toBe('same-origin');
});
it('GET 요청에는 CSRF 헤더를 붙이지 않는다', async () => {
  vi.stubGlobal('document', { cookie: 'XSRF-TOKEN=abc' });
  const fetch = vi.fn().mockResolvedValue(reply({ balance: 1 }));
  vi.stubGlobal('fetch', fetch);
  await getBalance();
  expect(new Headers((fetch.mock.calls[0][1] as RequestInit).headers).has('X-XSRF-TOKEN')).toBe(false);
});
it('CSRF 거절(403)이면 GET으로 토큰을 새로 받고 한 번만 다시 보낸다', async () => {
  const fetch = vi.fn()
    .mockResolvedValueOnce(reply({ code: 'FORBIDDEN', message: '거부' }, 403))
    .mockResolvedValueOnce(reply({ status: 'UP' }))
    .mockResolvedValueOnce(reply({ code: 'FORBIDDEN', message: '거부' }, 403));
  vi.stubGlobal('fetch', fetch);
  await expect(call('/api/me/nickname', json('PATCH', {}), anything)).rejects.toMatchObject({ status: 403, code: 'FORBIDDEN' });
  expect(fetch.mock.calls.map((c) => c[0])).toEqual(['/api/me/nickname', '/api/health', '/api/me/nickname']);
});
it('GET의 403은 다시 보내지 않는다', async () => {
  const fetch = vi.fn().mockResolvedValue(reply({ code: 'FORBIDDEN', message: '거부' }, 403));
  vi.stubGlobal('fetch', fetch);
  await expect(getBalance()).rejects.toBeInstanceOf(ApiError);
  expect(fetch).toHaveBeenCalledTimes(1);
});
it('로그인이 필요하면 401 ApiError, 서버 오류는 미확정으로 구분한다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ code: 'UNAUTHENTICATED', message: '로그인이 필요합니다.' }, 401)));
  await expect(getBalance()).rejects.toMatchObject({ status: 401, code: 'UNAUTHENTICATED' });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('<html>', { status: 502 })));
  await expect(getBalance()).rejects.toBeInstanceOf(UncertainError);
});
it('본문 없는 204 응답도 검사 함수로 받아들일 수 있다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 204 })));
  await expect(call('/api/auth/logout', { method: 'POST' }, (b): b is undefined => b === undefined)).resolves.toBeUndefined();
});

it('잔액 갱신 잠금은 모두 풀릴 때 한 번만 다시 읽게 알린다', () => {
  const changed = vi.fn();
  vi.stubGlobal('window', new EventTarget());
  window.addEventListener(CHIPS_CHANGED, changed);
  const first = holdChips(); const second = holdChips();
  expect(chipsHeld()).toBe(true);
  first(); first();
  expect(chipsHeld()).toBe(true); expect(changed).not.toHaveBeenCalled();
  second();
  expect(chipsHeld()).toBe(false); expect(changed).toHaveBeenCalledTimes(1);
});

it('충전 안내에 오늘 남은 무료 충전 횟수를 붙인다', () => {
  expect(chargedText({ remainingToday: 2 })).toBe('10,000칩을 충전했어요. 오늘 무료 충전 2번 남았어요.');
  expect(chargedText({})).toBe('10,000칩을 충전했어요.');
});
