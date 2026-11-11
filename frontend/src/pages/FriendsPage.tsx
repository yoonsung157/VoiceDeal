import { useCallback, useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { ROUTE_HREF } from '../app/routes';
import { ApiError } from '../shared/api/client';
import { NameTag } from '../shared/ui/NameTag';
import { browserStorage } from '../shared/storage';
import {
  GAME_LABELS, acceptFriend, cancelInvite, declineFriend, getOverview, inviteFriend, removeFriend, requestFriend, roomHref,
  searchPeople, secondsLeft,
} from '../features/friends/api';
import type { Found, InviteGame, Overview, Relation } from '../features/friends/api';
import { FRIENDS_CHANGED, announceFriendsChanged } from '../features/friends/FriendPulse';

const REFRESH_MS = 15_000;
const FRIEND_COUNT_KEY = 'voicedeal.friendCount';
const GAMES: InviteGame[] = ['SEVEN_POKER', 'HILO', 'HOLDEM'];
const RELATION_TEXT: Record<Exclude<Relation, 'NONE' | 'INCOMING'>, string> = { FRIEND: '친구', OUTGOING: '요청 보냄' };
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.';

/**
 * 친구 화면(#/friends, 2026-11-05 사용자 지시). 닉네임으로 찾아 요청하고, 받은 요청을 수락·거절하고, 친구의 접속 중·지금 앉은
 * 멀티 방을 보고, 친구에게 멀티 게임 초대를 보낸다. 받은 초대 수락은 상단 알림(FriendPulse)에서 한다.
 */
export function FriendsPage() {
  const [overview, setOverview] = useState<Overview>();
  const [query, setQuery] = useState('');
  const [found, setFound] = useState<Found[]>();
  const [message, setMessage] = useState<{ text: string; ok: boolean }>();
  const [busy, setBusy] = useState(false);
  const [now, setNow] = useState(() => Date.now());
  // 불러오는 동안 깔아 둘 친구 줄 수: 지난번 친구 수(0~8). 처음이면 0(안내 한 줄 자리).
  const [slots] = useState(() => { const n = Number(browserStorage.get(FRIEND_COUNT_KEY)); return Number.isInteger(n) && n > 0 ? Math.min(n, 8) : 0; });
  useEffect(() => { if (overview) browserStorage.set(FRIEND_COUNT_KEY, String(overview.friends.length)); }, [overview]);

  const load = useCallback(() => {
    getOverview().then(setOverview).catch((error) => setMessage({ text: errorText(error), ok: false }));
  }, []);
  useEffect(() => {
    load();
    const timer = setInterval(load, REFRESH_MS);
    const tick = setInterval(() => setNow(Date.now()), 1000);
    window.addEventListener(FRIENDS_CHANGED, load);
    return () => { clearInterval(timer); clearInterval(tick); window.removeEventListener(FRIENDS_CHANGED, load); };
  }, [load]);

  /** 요청을 보내고 목록·검색 결과·상단 배지를 다시 받는다. */
  const run = async (action: () => Promise<unknown>, done: string) => {
    setBusy(true);
    try {
      await action();
      setMessage({ text: done, ok: true });
      announceFriendsChanged();
      if (found && query.trim()) setFound(await searchPeople(query.trim()));
    } catch (error) {
      setMessage({ text: errorText(error), ok: false });
    } finally {
      setBusy(false);
      load();
    }
  };
  const search = async (event: FormEvent) => {
    event.preventDefault();
    const q = query.trim();
    if (!q) return;
    try { setFound(await searchPeople(q)); setMessage(undefined); } catch (error) { setMessage({ text: errorText(error), ok: false }); }
  };

  return <section className="friends-page" aria-labelledby="friends-title">
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <h1 id="friends-title">친구</h1>
    {message && <p role={message.ok ? 'status' : 'alert'} className={message.ok ? 'friends-ok' : 'message'}>{message.text}</p>}

    <section className="friends-panel" aria-labelledby="friends-search-title">
      <h2 id="friends-search-title">친구 찾기</h2>
      <form className="friends-search" onSubmit={(e) => void search(e)}>
        <label className="field">닉네임<input value={query} maxLength={30} onChange={(e) => setQuery(e.target.value)} placeholder="앞 글자만 써도 돼요" /></label>
        <button className="primary" disabled={!query.trim()}>찾기</button>
      </form>
      {found && (found.length === 0 ? <p className="muted">찾는 닉네임이 없어요.</p>
        : <ul className="friends-list">{found.map((person) => <li key={person.userId}>
          <NameTag name={person.nickname} frame={person.nameFrame} color={person.nameColor} />
          {person.relation === 'NONE' ? <button type="button" className="primary" disabled={busy}
            onClick={() => void run(() => requestFriend(person.userId), `${person.nickname}님에게 친구 요청을 보냈어요.`)}>친구 요청</button>
            : person.relation === 'INCOMING' ? <button type="button" className="primary" disabled={busy}
              onClick={() => void run(() => acceptFriend(person.userId), `${person.nickname}님과 친구가 됐어요.`)}>요청 수락</button>
            : <span className="muted">{RELATION_TEXT[person.relation]}</span>}
        </li>)}</ul>)}
    </section>

    {overview && overview.incoming.length > 0 && <section className="friends-panel" aria-labelledby="friends-incoming-title">
      <h2 id="friends-incoming-title">받은 친구 요청 {overview.incoming.length}</h2>
      <ul className="friends-list">{overview.incoming.map((person) => <li key={person.userId}>
        <NameTag name={person.nickname} frame={person.nameFrame} color={person.nameColor} />
        <span className="friends-actions">
          <button type="button" className="primary" disabled={busy} onClick={() => void run(() => acceptFriend(person.userId), `${person.nickname}님과 친구가 됐어요.`)}>수락</button>
          <button type="button" className="ghost" disabled={busy} onClick={() => void run(() => declineFriend(person.userId), '요청을 거절했어요.')}>거절</button>
        </span>
      </li>)}</ul>
    </section>}

    <section className="friends-panel" aria-labelledby="friends-list-title">
      <h2 id="friends-list-title">내 친구 {overview ? overview.friends.length : ''}</h2>
      {!overview && !slots ? <p className="muted" role="status">친구 목록을 불러오는 중</p>
        : !overview ? <ul className="friends-list" aria-hidden="true">{Array.from({ length: slots }, (_, i) => <li key={i} className="friend-row placeholder-row">
        <div className="friend-who"><span className="dot" /><span>&nbsp;</span></div><div className="friends-actions"><button type="button" className="ghost" tabIndex={-1} disabled>&nbsp;</button></div>
      </li>)}</ul>
        : overview.friends.length === 0 ? <p className="muted">아직 친구가 없어요. 위에서 닉네임으로 찾아 요청해 보세요.</p>
        : <ul className="friends-list">{overview.friends.map((friend) => {
          const sent = overview.invitesOut.find((i) => i.to.userId === friend.userId && secondsLeft(i.expiresAt, now) > 0);
          return <li key={friend.userId} className="friend-row">
            <div className="friend-who">
              <span className={`dot${friend.online ? ' ok' : ''}`} aria-hidden="true" />
              <NameTag name={friend.nickname} frame={friend.nameFrame} color={friend.nameColor} />
              <span className="muted">{friend.online ? '접속 중' : '오프라인'}</span>
              {friend.room && <a className="friend-room" href={roomHref(friend.room.game, friend.room.roomId)}>
                {GAME_LABELS[friend.room.game]} · {friend.room.name} 방에 있어요 →</a>}
            </div>
            <div className="friends-actions">
              {sent ? <>
                <span className="muted">{GAME_LABELS[sent.game]} 초대 보냄 · {secondsLeft(sent.expiresAt, now)}초</span>
                <button type="button" className="ghost" disabled={busy} onClick={() => void run(() => cancelInvite(sent.id), '초대를 취소했어요.')}>취소</button>
              </> : GAMES.map((game) => <button key={game} type="button" className="ghost" disabled={busy}
                onClick={() => void run(() => inviteFriend(friend.userId, game), `${friend.nickname}님에게 ${GAME_LABELS[game]} 초대를 보냈어요. 받으면 방이 만들어지고 바로 들어가요.`)}>
                {GAME_LABELS[game]} 초대</button>)}
              <button type="button" className="danger" disabled={busy} onClick={() => {
                if (window.confirm(`${friend.nickname}님을 친구에서 지울까요?`)) void run(() => removeFriend(friend.userId), '친구에서 지웠어요.');
              }}>삭제</button>
            </div>
          </li>;
        })}</ul>}
    </section>

    {overview && overview.outgoing.length > 0 && <section className="friends-panel" aria-labelledby="friends-outgoing-title">
      <h2 id="friends-outgoing-title">보낸 친구 요청</h2>
      <ul className="friends-list">{overview.outgoing.map((person) => <li key={person.userId}>
        <NameTag name={person.nickname} frame={person.nameFrame} color={person.nameColor} />
        <button type="button" className="ghost" disabled={busy} onClick={() => void run(() => removeFriend(person.userId), '요청을 취소했어요.')}>요청 취소</button>
      </li>)}</ul>
    </section>}
  </section>;
}
