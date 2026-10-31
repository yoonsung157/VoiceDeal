import { useEffect, useState } from 'react';

// 서버 설정 없이 정적 호스팅에서도 새로고침·뒤로가기가 되도록 주소의 해시로 화면을 고른다.
export type Route = 'home' | 'baccarat' | 'blackjack' | 'voice-lab';
export const ROUTE_HREF: Record<Route, string> = { home: '#/', baccarat: '#/baccarat', blackjack: '#/blackjack', 'voice-lab': '#/voice-lab' };

/** 모르는 주소는 로비로 보낸다. */
export function parseRoute(hash: string): Route {
  const path = hash.replace(/^#\/?/, '').split(/[?#]/)[0].replace(/\/+$/, '');
  return path === 'baccarat' || path === 'blackjack' || path === 'voice-lab' ? path : 'home';
}

export function useRoute(): Route {
  const [route, setRoute] = useState(() => parseRoute(window.location.hash));
  useEffect(() => {
    const change = () => { setRoute(parseRoute(window.location.hash)); window.scrollTo(0, 0); };
    window.addEventListener('hashchange', change);
    return () => window.removeEventListener('hashchange', change);
  }, []);
  return route;
}
