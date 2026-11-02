import { createContext, useContext } from 'react';
import type { Me } from './api';

/** 로그인한 사용자. App이 로그인 상태일 때만 제공한다. */
export interface Session { me: Me; update: (me: Me) => void; signedOut: () => void }

export const SessionContext = createContext<Session | null>(null);

export function useSession(): Session {
  const session = useContext(SessionContext);
  if (!session) throw new Error('useSession은 로그인한 화면 안에서만 쓸 수 있어요.');
  return session;
}
