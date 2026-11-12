import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { ROUTE_HREF } from '../../app/routes';
import { GAME_LABELS, acceptInvite, declineInvite, getPulse, isPlaying, nextStarted, roomHref, secondsLeft } from './api';
import type { Invite, Pulse, Started } from './api';

const REFRESH_MS = 15_000;
/** 친구 화면에서 요청·초대를 바꾸면 이 이벤트로 상단 배지·알림을 바로 다시 받는다. */
export const FRIENDS_CHANGED = 'voicedeal:friends-changed';
export const announceFriendsChanged = () => window.dispatchEvent(new Event(FRIENDS_CHANGED));
const HANDLED_KEY = 'voicedeal.friends.started';

function loadHandled(): Set<number> {
  try { return new Set(JSON.parse(sessionStorage.getItem(HANDLED_KEY) ?? '[]') as number[]); } catch { return new Set(); }
}
function saveHandled(handled: Set<number>) {
  try { sessionStorage.setItem(HANDLED_KEY, JSON.stringify([...handled].slice(-20))); } catch { /* 저장 못 해도 이번 화면에서는 기억한다. */ }
}

/**
 * 상단 바의 친구 메뉴와 게임 초대 알림. 15초마다(그리고 화면을 옮기거나 창으로 돌아올 때) 요약을 받아
 * 받은 친구 요청·초대 수를 배지로 보이고, 받은 초대는 화면 아래 알림으로 수락·거절하게 한다.
 * 내가 보낸 초대를 친구가 받으면 서버가 이미 나를 앉혀 두었으므로 그 방으로 데려간다(한 초대에 한 번).
 */
export function FriendPulse({ userId }: { userId: number }) {
  const [pulse, setPulse] = useState<Pulse>();
  const [dismissed, setDismissed] = useState<number[]>([]);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string>();
  const [now, setNow] = useState(() => Date.now());
  // 게임 중에 친구가 초대를 받으면 바로 옮기지 않고 이 방으로 가는 버튼을 보여 준다.
  const [ready, setReady] = useState<Started>();
  const handled = useRef(loadHandled());
  // 화면을 떠난 뒤(로그아웃 등) 늦게 온 요약으로 다음 사람의 화면을 옮기지 않게 한다.
  const alive = useRef(true);
  useEffect(() => () => { alive.current = false; }, []);

  const load = useCallback(() => {
    getPulse().then((next) => {
      if (!alive.current) return;
      // 남은 초는 이 시각부터 센다(알림이 없던 동안 멈춰 있던 시계로 세면 3분보다 길게 보인다).
      setNow(Date.now());
      setPulse(next);
      const started = nextStarted(next, handled.current, window.location.hash);
      if (started) {
        handled.current.add(started.inviteId);
        saveHandled(handled.current);
        // 블랙잭 판·스퀴즈 공개·다른 포커 방의 내 차례 중에 갑자기 옮기면 그 판을 버려 두게 된다(2026-11-11 점검 ⑰).
        if (isPlaying(window.location.hash)) {
          setReady(started);
        } else {
          window.location.hash = roomHref(started.game, started.roomId);
          setNotice(`친구가 초대를 받아 ${GAME_LABELS[started.game]} 방으로 들어왔어요.`);
        }
      }
    }).catch(() => { /* 다음 갱신 때 다시 받는다. */ });
  }, []);
  useEffect(() => {
    load();
    const timer = setInterval(load, REFRESH_MS);
    window.addEventListener('hashchange', load);
    window.addEventListener('focus', load);
    window.addEventListener(FRIENDS_CHANGED, load);
    return () => {
      clearInterval(timer);
      window.removeEventListener('hashchange', load);
      window.removeEventListener('focus', load);
      window.removeEventListener(FRIENDS_CHANGED, load);
    };
  }, [userId, load]);

  const invite: Invite | undefined = pulse?.invitesIn.find((i) => !dismissed.includes(i.id) && secondsLeft(i.expiresAt, now) > 0);
  useEffect(() => {
    if (!invite && !notice) return;
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [invite, notice]);
  useEffect(() => {
    if (!notice) return;
    const timer = setTimeout(() => setNotice(undefined), 6000);
    return () => clearTimeout(timer);
  }, [notice]);

  const accept = async (target: Invite) => {
    setBusy(true);
    try {
      const started = await acceptInvite(target.id);
      setDismissed((d) => [...d, target.id]);
      window.location.hash = roomHref(started.game, started.roomId);
      setNotice(`${target.from.nickname}님과 ${GAME_LABELS[started.game]} 방에 들어왔어요.`);
    } catch (error) {
      setNotice(error instanceof ApiError ? error.message : '초대를 받지 못했어요. 잠시 뒤 다시 눌러 주세요.');
    } finally {
      setBusy(false);
      load();
    }
  };
  const decline = (target: Invite) => {
    setDismissed((d) => [...d, target.id]);
    declineInvite(target.id).catch(() => { /* 이미 닫혔으면 그대로 둔다. */ }).finally(load);
  };

  const count = (pulse?.incomingRequests ?? 0) + (pulse?.invitesIn.length ?? 0);
  return <>
    <a className="topbar-link friends-link" href={ROUTE_HREF.friends} title="친구">
      친구{count > 0 && <span className="inbox-badge" aria-label={`새 요청·초대 ${count}개`}>{count > 99 ? '99+' : count}</span>}
    </a>
    {(invite || notice || ready) && <div className="friend-toast" role={invite ? 'alertdialog' : 'status'} aria-live="polite">
      {ready && !invite && <>
        <p>친구가 초대를 받아 <b>{GAME_LABELS[ready.game]}</b> 방에 내 자리가 잡혔어요. 지금 하던 게임을 마치고 들어가세요.
          <span className="muted"> 친구 화면에서도 들어갈 수 있어요.</span></p>
        <div className="friend-toast-actions">
          <a className="button primary" href={roomHref(ready.game, ready.roomId)} onClick={() => setReady(undefined)}>방으로 가기</a>
          <button type="button" className="ghost" onClick={() => setReady(undefined)}>닫기</button>
        </div>
      </>}
      {invite && <>
        <p><b>{invite.from.nickname}</b>님이 <b>{GAME_LABELS[invite.game]}</b> 같이 하자고 해요 <span className="muted">· {secondsLeft(invite.expiresAt, now)}초</span></p>
        <div className="friend-toast-actions">
          <button type="button" className="primary" disabled={busy} onClick={() => void accept(invite)}>{busy ? '방 만드는 중…' : '수락'}</button>
          <button type="button" className="ghost" disabled={busy} onClick={() => decline(invite)}>거절</button>
        </div>
      </>}
      {notice && <p className="friend-toast-notice">{notice}</p>}
    </div>}
  </>;
}
