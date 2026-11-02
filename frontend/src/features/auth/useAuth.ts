import { useCallback, useEffect, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { getMe } from './api';
import type { Me } from './api';

export type AuthState =
  | { status: 'loading' }
  | { status: 'anonymous' }
  | { status: 'authenticated'; me: Me }
  | { status: 'error'; message: string };

export function useAuth() {
  const [state, setState] = useState<AuthState>({ status: 'loading' });
  useEffect(() => {
    // 서버가 이 응답에 CSRF 쿠키도 실어 보내므로, 첫 로그인·가입 POST 전에 토큰이 준비된다.
    const controller = new AbortController();
    getMe(controller.signal)
      .then((me) => setState({ status: 'authenticated', me }))
      .catch((error) => {
        if (controller.signal.aborted) return;
        setState(error instanceof ApiError && error.status === 401 ? { status: 'anonymous' }
          : { status: 'error', message: '로그인 상태를 확인하지 못했어요. 새로고침해 주세요.' });
      });
    return () => controller.abort();
  }, []);
  const signedIn = useCallback((me: Me) => setState({ status: 'authenticated', me }), []);
  const signedOut = useCallback(() => setState({ status: 'anonymous' }), []);
  return { state, signedIn, signedOut };
}
