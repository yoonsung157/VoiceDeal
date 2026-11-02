import { useState } from 'react';
import type { FormEvent } from 'react';
import { ANTE, MIN_BUY_IN } from './flow';
import { roomHref, useSevenPokerLobby } from './useSevenPoker';
import type { LinkStatus } from './socket';

export const LINK_TEXT: Record<LinkStatus, string> = { connecting: '실시간 연결 중', live: '실시간 연결됨', down: '실시간 연결 끊김 · 다시 연결 중' };

export function SevenPokerLobby() {
  const lobby = useSevenPokerLobby();
  const [name, setName] = useState('');
  const myRoomId = lobby.list?.myRoomId ?? null;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (name.trim()) lobby.create(name);
  };

  return <section className="poker-lobby" aria-labelledby="poker-lobby-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">MULTIPLAYER · 2~4 PLAYERS · ANTE {ANTE}</p>
        <h2 id="poker-lobby-title">세븐 포커 방 목록</h2>
      </div>
      <p className={`link-status link-${lobby.link}`} role="status">{LINK_TEXT[lobby.link]}</p>
    </div>

    {myRoomId !== null && <p className="poker-notice">앉아 있는 방이 있어요. <a href={roomHref(myRoomId)}>내 방으로 돌아가기 →</a></p>}

    <form className="poker-create" onSubmit={submit}>
      <label className="field">새 방 이름
        <input value={name} maxLength={30} onChange={(e) => setName(e.target.value)} placeholder="예: 초보만" disabled={myRoomId !== null} />
      </label>
      <button type="submit" className="primary" disabled={lobby.busy || !name.trim() || myRoomId !== null}>방 만들기</button>
    </form>
    <p className="muted">앉으려면 {MIN_BUY_IN.toLocaleString('ko-KR')}칩 이상 있어야 해요. 판마다 앤티 {ANTE}칩을 내고, 팟마다 수수료 5%를 떼요.</p>

    {lobby.list === null ? <p className="status">방 목록을 불러오는 중</p>
      : lobby.list.rooms.length === 0 ? <p className="status">열린 방이 없어요. 새 방을 만들어 보세요.</p>
      : <ul className="room-list">
        {lobby.list.rooms.map((room) => <li key={room.id}>
          <div>
            <b>{room.name}</b>
            <span className="muted"> · {room.players}/4명{room.inHand ? ' · 게임 중' : ' · 대기 중'}</span>
          </div>
          {room.id === myRoomId ? <a className="button" href={roomHref(room.id)}>돌아가기</a>
            : <button type="button" disabled={lobby.busy || myRoomId !== null || room.players >= 4} onClick={() => lobby.join(room.id)}>
              {room.players >= 4 ? '가득 참' : '들어가기'}</button>}
        </li>)}
      </ul>}

    {lobby.message && <p className="message" role="alert">{lobby.message}</p>}
  </section>;
}
