import { useCallback, useEffect, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { getMe } from './api';
import type { Me } from './api';

export type AuthState =
  | { status: 'loading' }
  | { status: 'reconnecting' }
  | { status: 'anonymous' }
  | { status: 'authenticated'; me: Me }
  | { status: 'error'; message: string };

/** 다시 확인하는 간격. */
export const AUTH_RETRY_MS = 3000;
/** 한 번 확인을 기다리는 최대 시간. 서버가 답하지 않으면 끊고 다시 확인한다. */
export const AUTH_ATTEMPT_TIMEOUT_MS = 5000;
/** 이만큼 다시 확인해도 안 되면 멈추고 새로고침을 안내한다(약 2~5분, 배포·재시작보다 넉넉하게). */
export const AUTH_MAX_RETRIES = 40;

export function useAuth() {
  const [state, setState] = useState<AuthState>({ status: 'loading' });
  useEffect(() => {
    // 서버가 이 응답에 CSRF 쿠키도 실어 보내므로, 첫 로그인·가입 POST 전에 토큰이 준비된다.
    // 배포·재시작 중이라 연결이 안 되거나 5xx(UncertainError)면 몇 초 뒤 다시 확인한다. 401은 로그인 화면, 다른 4xx는 오류로 끝낸다.
    let active = true;
    let controller: AbortController | undefined;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const attempt = (retries: number) => {
      const current = new AbortController();
      controller = current;
      const timeout = setTimeout(() => current.abort(), AUTH_ATTEMPT_TIMEOUT_MS);
      getMe(current.signal)
        .then((me) => { if (active) setState({ status: 'authenticated', me }); })
        .catch((error) => {
          if (!active) return;
          if (error instanceof ApiError) {
            setState(error.status === 401 ? { status: 'anonymous' }
              : { status: 'error', message: '로그인 상태를 확인하지 못했어요. 새로고침해 주세요.' });
          } else if (retries >= AUTH_MAX_RETRIES) {
            setState({ status: 'error', message: '서버에 연결하지 못했어요. 잠시 뒤 새로고침해 주세요.' });
          } else {
            setState({ status: 'reconnecting' });
            timer = setTimeout(() => attempt(retries + 1), AUTH_RETRY_MS);
          }
        })
        .finally(() => clearTimeout(timeout));
    };
    attempt(0);
    return () => { active = false; clearTimeout(timer); controller?.abort(); };
  }, []);
  const signedIn = useCallback((me: Me) => setState({ status: 'authenticated', me }), []);
  const signedOut = useCallback(() => setState({ status: 'anonymous' }), []);
  return { state, signedIn, signedOut };
}
