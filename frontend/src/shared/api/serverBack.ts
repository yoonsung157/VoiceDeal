/**
 * 서버가 잠깐 멈췄다가(배포·재시작) 돌아온 순간을 화면에 알린다.
 * API 요청이 연결 실패·5xx로 끝나면 3초마다 `/api/health`를 확인하고, 한 번이라도 응답이 없다가 다시 응답하면
 * SERVER_BACK 이벤트를 한 번 보낸다. 한 번만 읽고 마는 화면(로비 최근 게임·랭킹·상점 등)은 이 이벤트로 다시 읽는다.
 * 확인에서 처음 응답이 없을 때는 SERVER_DOWN을 한 번 보내 상단 서버 표시가 "다시 연결하는 중"으로 바뀌게 한다.
 * 첫 확인부터 서버가 응답하면(특정 요청만 5xx) 알리지 않는다 — 그 요청을 3초마다 다시 부르는 고리가 생기지 않게.
 */
export const SERVER_BACK = 'voicedeal:server-back';
export const SERVER_DOWN = 'voicedeal:server-down';
export const SERVER_PROBE_MS = 3000;

let probing = false;

async function healthy(): Promise<boolean> {
  try {
    const response = await fetch('/api/health', { credentials: 'same-origin', cache: 'no-store' });
    return response.ok;
  } catch {
    return false;
  }
}

/** API 클라이언트가 연결 실패·5xx 때 부른다. 이미 확인 중이면 아무것도 하지 않는다. */
export function noteServerTrouble(): void {
  if (probing || typeof window === 'undefined') return;
  probing = true;
  let wasDown = false;
  const check = async () => {
    if (await healthy()) {
      probing = false;
      if (wasDown) window.dispatchEvent(new Event(SERVER_BACK));
      return;
    }
    if (!wasDown) window.dispatchEvent(new Event(SERVER_DOWN));
    wasDown = true;
    setTimeout(() => { void check(); }, SERVER_PROBE_MS);
  };
  setTimeout(() => { void check(); }, SERVER_PROBE_MS);
}

/** 서버가 돌아왔을 때 부를 함수를 등록한다. 돌려준 함수로 해제한다. */
export function onServerBack(run: () => void): () => void {
  if (typeof window === 'undefined') return () => {};
  window.addEventListener(SERVER_BACK, run);
  return () => window.removeEventListener(SERVER_BACK, run);
}

/** 서버가 응답하지 않는 것을 처음 확인했을 때 부를 함수를 등록한다. 돌려준 함수로 해제한다. */
export function onServerDown(run: () => void): () => void {
  if (typeof window === 'undefined') return () => {};
  window.addEventListener(SERVER_DOWN, run);
  return () => window.removeEventListener(SERVER_DOWN, run);
}

/** 테스트에서 확인 상태를 처음으로 돌린다. */
export const resetServerProbe = () => { probing = false; };
