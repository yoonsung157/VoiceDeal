import { useRef, useState } from 'react';
import type { FormEvent, PointerEvent } from 'react';
import { ANTE, MIN_BUY_IN } from './flow';
import { roomHref, useSevenPokerLobby } from './useSevenPoker';
import type { RoomSummary } from './api';
import type { LinkStatus } from './socket';
import { SevenPokerHelp } from './SevenPokerHelp';

export const LINK_TEXT: Record<LinkStatus, string> = { connecting: '실시간 연결 중', live: '실시간 연결됨', down: '실시간 연결 끊김 · 다시 연결 중' };
/** 가로 한 줄에 최소로 두는 방 칸 수. 모자라면 빈방으로 채운다. */
export const ROOM_SLOTS = 4;
/** 마우스를 이만큼(px) 넘게 움직여야 끌기로 본다. 그보다 짧으면 버튼 클릭으로 둔다. */
const DRAG_THRESHOLD = 6;

/** 방들을 가로 한 줄에 놓고 뒤에 빈방(null)을 붙인다. 최소 ROOM_SLOTS칸, 방이 그보다 많아도 끝에 빈방 한 칸을 둔다. */
export function roomSlots(rooms: RoomSummary[]): (RoomSummary | null)[] {
  const length = Math.max(ROOM_SLOTS, rooms.length + 1);
  return Array.from({ length }, (_, i) => rooms[i] ?? null);
}

/** 방 목록을 불러오는 동안 같은 크기의 빈 칸 줄을 먼저 깔아, 다 불러온 뒤 아래 "새 방 만들기"가 밀려 내려가지 않게 한다. */
export function RoomRowPlaceholder() {
  return <>
    <ul className="room-row" aria-hidden="true">
      {Array.from({ length: ROOM_SLOTS }, (_, i) => <li key={i} className="room-empty placeholder-row placeholder-hide-text"><b>빈방</b><span className="muted">아래에서 새 방을 만들 수 있어요</span></li>)}
    </ul>
    <p className="room-row-hint muted" role="status">방 목록을 불러오는 중</p>
  </>;
}

/** 마우스로 가로 목록을 끌어 넘긴다. 터치는 브라우저 기본 가로 스크롤(scroll-snap)을 쓴다. */
export function useDragScroll() {
  const drag = useRef<{ x: number; left: number; moved: boolean } | null>(null);
  const [dragging, setDragging] = useState(false);
  return {
    dragging,
    onPointerDown: (e: PointerEvent<HTMLUListElement>) => {
      if (e.pointerType === 'mouse' && e.button === 0) drag.current = { x: e.clientX, left: e.currentTarget.scrollLeft, moved: false };
    },
    onPointerMove: (e: PointerEvent<HTMLUListElement>) => {
      const d = drag.current;
      if (!d) return;
      const dx = e.clientX - d.x;
      if (!d.moved && Math.abs(dx) < DRAG_THRESHOLD) return;
      if (!d.moved) { d.moved = true; setDragging(true); e.currentTarget.setPointerCapture(e.pointerId); }
      e.currentTarget.scrollLeft = d.left - dx;
    },
    onPointerUp: (e: PointerEvent<HTMLUListElement>) => {
      const d = drag.current;
      drag.current = null;
      if (!d?.moved) return;
      setDragging(false);
      // 끌기를 놓은 곳에서 가까운 방 칸으로 맞춘다.
      const el = e.currentTarget;
      const lefts = Array.from(el.children, (c) => (c as HTMLElement).offsetLeft - el.offsetLeft);
      const nearest = lefts.reduce((a, b) => Math.abs(b - el.scrollLeft) < Math.abs(a - el.scrollLeft) ? b : a, 0);
      el.scrollTo({ left: nearest, behavior: 'smooth' });
    },
  };
}

export function SevenPokerLobby() {
  const lobby = useSevenPokerLobby();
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
        <p className="eyebrow">MULTIPLAYER · 2~4 PLAYERS · ANTE {ANTE}</p>
        <div className="title-row"><h1 id="poker-lobby-title">세븐 포커 방 목록</h1><SevenPokerHelp /></div>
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
                  <span className="muted">{room.players}/4명{room.inHand ? ' · 게임 중' : ' · 대기 중'}</span>
                </div>
                {room.id === myRoomId ? <a className="button" href={roomHref(room.id)} draggable={false}>돌아가기</a>
                  : <button type="button" disabled={lobby.busy || myRoomId !== null || room.players >= 4} onClick={() => lobby.join(room.id)}>
                    {room.players >= 4 ? '가득 참' : '들어가기'}</button>}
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
    <p className="muted">앉으려면 {MIN_BUY_IN.toLocaleString('ko-KR')}칩 이상 있어야 해요. 판마다 앤티 {ANTE}칩을 내고, 팟마다 수수료 5%를 떼요.</p>
  </section>;
}
