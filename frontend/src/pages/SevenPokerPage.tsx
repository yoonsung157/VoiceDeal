import { ROUTE_HREF, parseRoomId, useHash } from '../app/routes';
import { SevenPokerLobby } from '../features/sevenPoker/SevenPokerLobby';
import { SevenPokerRoom } from '../features/sevenPoker/SevenPokerRoom';

/** #/seven-poker는 방 목록, #/seven-poker/<방 번호>는 그 방이다. */
export function SevenPokerPage() {
  const roomId = parseRoomId(useHash());
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    {roomId === null ? <SevenPokerLobby /> : <SevenPokerRoom key={roomId} roomId={roomId} />}
  </>;
}
