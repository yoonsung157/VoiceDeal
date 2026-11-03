import { ROUTE_HREF, parseRoomId, useHash } from '../app/routes';
import { HoldemLobby } from '../features/holdem/HoldemLobby';
import { HoldemRoom } from '../features/holdem/HoldemRoom';

/** #/holdem은 방 목록, #/holdem/<방 번호>는 그 방이다. */
export function HoldemPage() {
  const roomId = parseRoomId(useHash(), 'holdem');
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    {roomId === null ? <HoldemLobby /> : <HoldemRoom key={roomId} roomId={roomId} />}
  </>;
}
