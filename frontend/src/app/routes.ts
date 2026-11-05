import { useEffect, useState } from 'react';

// 서버 설정 없이 정적 호스팅에서도 새로고침·뒤로가기가 되도록 주소의 해시로 화면을 고른다.
export type Route = 'home' | 'baccarat' | 'blackjack' | 'seven-poker' | 'slot' | 'roulette' | 'sic-bo' | 'video-poker' | 'dragon-tiger' | 'raccoon-hunt' | 'ultimate-holdem' | 'holdem' | 'hilo' | 'crash' | 'raccoon-race' | 'baccarat-squeeze' | 'dragon-tiger-squeeze' | 'voice-lab' | 'admin' | 'my' | 'shop' | 'friends';
export const ROUTE_HREF: Record<Route, string> = { home: '#/', baccarat: '#/baccarat', blackjack: '#/blackjack', 'seven-poker': '#/seven-poker', slot: '#/slot', roulette: '#/roulette', 'sic-bo': '#/sic-bo', 'video-poker': '#/video-poker', 'dragon-tiger': '#/dragon-tiger', 'raccoon-hunt': '#/raccoon-hunt', 'ultimate-holdem': '#/ultimate-holdem', holdem: '#/holdem', hilo: '#/hilo', crash: '#/crash', 'raccoon-race': '#/raccoon-race', 'baccarat-squeeze': '#/baccarat-squeeze', 'dragon-tiger-squeeze': '#/dragon-tiger-squeeze', 'voice-lab': '#/voice-lab', admin: '#/admin', my: '#/my', shop: '#/shop', friends: '#/friends' };

/** 모르는 주소는 로비로 보낸다. */
export function parseRoute(hash: string): Route {
  const path = hash.replace(/^#\/?/, '').split(/[?#]/)[0].replace(/\/+$/, '');
  if (path === 'seven-poker' || path.startsWith('seven-poker/')) return 'seven-poker';
  if (path === 'holdem' || path.startsWith('holdem/')) return 'holdem';
  if (path === 'hilo' || path.startsWith('hilo/')) return 'hilo';
  return path === 'baccarat' || path === 'blackjack' || path === 'slot' || path === 'roulette' || path === 'sic-bo' || path === 'video-poker' || path === 'dragon-tiger' || path === 'raccoon-hunt' || path === 'ultimate-holdem' || path === 'crash' || path === 'raccoon-race' || path === 'baccarat-squeeze' || path === 'dragon-tiger-squeeze' || path === 'voice-lab' || path === 'admin' || path === 'my' || path === 'shop' || path === 'friends' ? path : 'home';
}

/** 포커 방 주소(#/seven-poker/12, #/holdem/12, #/hilo/12)의 방 번호. 방 목록이거나 모르는 형식이면 null. */
export function parseRoomId(hash: string, game: 'seven-poker' | 'holdem' | 'hilo' = 'seven-poker'): number | null {
  const match = new RegExp(`^#/?${game}/(\\d{1,15})/?$`).exec(hash.split('?')[0]);
  return match ? Number(match[1]) : null;
}

/** 지금 주소의 해시. 같은 화면 안에서 해시만 바뀌어도 다시 그리기 위해 쓴다. */
export function useHash(): string {
  const [hash, setHash] = useState(() => window.location.hash);
  useEffect(() => {
    const change = () => setHash(window.location.hash);
    window.addEventListener('hashchange', change);
    return () => window.removeEventListener('hashchange', change);
  }, []);
  return hash;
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
