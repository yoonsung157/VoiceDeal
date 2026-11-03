import { ROUTE_HREF, parseRoomId, useHash } from '../app/routes';
import { HiLoLobby } from '../features/hilo/HiLoLobby';
import { HiLoRoom } from '../features/hilo/HiLoRoom';

/** #/hilo는 방 목록, #/hilo/<방 번호>는 그 방이다. */
export function HiLoPage() {
  const roomId = parseRoomId(useHash(), 'hilo');
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    {roomId === null ? <HiLoLobby /> : <HiLoRoom key={roomId} roomId={roomId} />}
  </>;
}
