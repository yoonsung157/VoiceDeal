import { useState } from 'react';
import type { FormEvent } from 'react';
import { LINK_TEXT, RoomRowPlaceholder, roomSlots, useDragScroll } from '../sevenPoker/SevenPokerLobby';
import { BIG_BLIND, MAX_SEATS, MIN_BUY_IN, SMALL_BLIND } from './flow';
import { roomHref, useHoldemLobby } from './useHoldem';
import { HoldemHelp } from './HoldemHelp';

export function HoldemLobby() {
  const lobby = useHoldemLobby();
  const [name, setName] = useState('');
  const myRoomId = lobby.list?.myRoomId ?? null;
  const dragScroll = useDragScroll();
  const slots = lobby.list ? roomSlots(lobby.list.rooms) : [];
  const roomCount = lobby.list?.rooms.length ?? 0;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (name.trim()) lobby.create(name);
  };

  return <section className="poker-lobby" aria-labelledby="poker-lobby-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">NO-LIMIT · 2~{MAX_SEATS} PLAYERS · BLINDS {SMALL_BLIND}/{BIG_BLIND}</p>
        <div className="title-row"><h2 id="poker-lobby-title">텍사스 홀덤 방 목록</h2><HoldemHelp /></div>
      </div>
      <p className={`link-status link-${lobby.link}`} role="status">{LINK_TEXT[lobby.link]}</p>
    </div>

    {myRoomId !== null && <p className="poker-notice">앉아 있는 방이 있어요. <a href={roomHref(myRoomId)}>내 방으로 돌아가기 →</a></p>}

    <div className="room-board">
      {lobby.list === null ? <RoomRowPlaceholder />
        : <>
          <ul className={`room-row${dragScroll.dragging ? ' dragging' : ''}`} aria-label="방 목록" onPointerDown={dragScroll.onPointerDown}
            onPointerMove={dragScroll.onPointerMove} onPointerUp={dragScroll.onPointerUp} onPointerCancel={dragScroll.onPointerUp}>
            {slots.map((room, i) => room === null
              ? i === roomCount
                // 첫 빈 칸에만 안내를 두고, 나머지는 테두리만 남겨 실제 방처럼 보이지 않게 한다(2026-11-12 점검).
                ? <li key={`empty-${i}`} className="room-empty">
                  <b>{roomCount ? '빈자리' : '아직 방이 없어요'}</b>
                  <span className="muted">아래에서 새 방을 만들 수 있어요</span>
                </li>
                : <li key={`empty-${i}`} className="room-empty room-blank" aria-hidden="true" />
              : <li key={room.id}>
                <div>
                  <b>{room.name}</b>
                  <span className="muted">{room.players}/{MAX_SEATS}명{room.inHand ? ' · 게임 중' : ' · 대기 중'}</span>
                </div>
                {room.id === myRoomId ? <a className="button" href={roomHref(room.id)} draggable={false}>돌아가기</a>
                  : <button type="button" disabled={lobby.busy || myRoomId !== null || room.players >= MAX_SEATS} onClick={() => lobby.join(room.id)}>
                    {room.players >= MAX_SEATS ? '가득 참' : '들어가기'}</button>}
              </li>)}
          </ul>
          <p className="room-row-hint muted">{roomCount ? `방 ${roomCount}개 · 옆으로 끌어서 더 보기` : '방이 생기면 여기에 보여요'}</p>
        </>}
    </div>

    {lobby.message && <p className="message" role="alert">{lobby.message}</p>}

    <form className="poker-create" onSubmit={submit}>
      <label className="field">새 방 이름
        <input value={name} maxLength={30} onChange={(e) => setName(e.target.value)} placeholder="예: 초보만" disabled={myRoomId !== null} />
      </label>
      <button type="submit" className="primary" disabled={lobby.busy || !name.trim() || myRoomId !== null}>방 만들기</button>
    </form>
    <p className="muted">앉으려면 {MIN_BUY_IN.toLocaleString('ko-KR')}칩 이상 있어야 해요. 블라인드는 {SMALL_BLIND}/{BIG_BLIND}칩, 팟마다 수수료 5%를 떼요.</p>
  </section>;
}
