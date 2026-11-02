import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { formatChips } from '../../shared/cards';
import { applyClaim, applyRead, claimChips, getInbox, markRead } from './api';
import type { Inbox } from './api';

const REFRESH_MS = 60_000;
const time = (value: string) => {
  const date = new Date(value);
  return Number.isNaN(date.valueOf()) ? '' : date.toLocaleString('ko-KR', { timeZone: 'Asia/Seoul', month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' });
};

/**
 * 상단 메시지함. 안 읽은 수를 배지로 보이고, 누르면 최근 메시지 목록이 열린다.
 * 칩이 붙은 메시지는 받기를 눌러야 잔액에 들어가며, 결과가 불명확하면 같은 요청 ID로만 다시 보낸다.
 */
export function InboxButton({ userId }: { userId: number }) {
  const [inbox, setInbox] = useState<Inbox>();
  const [open, setOpen] = useState(false);
  const [expanded, setExpanded] = useState<number>();
  const [pending, setPending] = useState<number>();
  const [notice, setNotice] = useState<{ id: number; text: string; ok: boolean }>();
  const retryKeys = useRef(new Map<number, string>());
  const root = useRef<HTMLDivElement>(null);

  const load = useCallback((signal?: AbortSignal) => {
    getInbox(signal).then(setInbox).catch(() => { /* 다음 갱신 때 다시 시도한다. */ });
  }, []);
  useEffect(() => {
    const controller = new AbortController();
    load(controller.signal);
    const refresh = () => load();
    const timer = setInterval(refresh, REFRESH_MS);
    window.addEventListener('hashchange', refresh);
    window.addEventListener('focus', refresh);
    return () => { controller.abort(); clearInterval(timer); window.removeEventListener('hashchange', refresh); window.removeEventListener('focus', refresh); };
  }, [userId, load]);
  useEffect(() => {
    if (!open) return;
    const close = (event: Event) => {
      if (event instanceof KeyboardEvent ? event.key === 'Escape' : !root.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener('keydown', close);
    document.addEventListener('pointerdown', close);
    return () => { document.removeEventListener('keydown', close); document.removeEventListener('pointerdown', close); };
  }, [open]);

  const toggle = () => { if (!open) load(); setOpen(!open); };
  const expand = (id: number) => {
    setExpanded(expanded === id ? undefined : id);
    const item = inbox?.items.find((entry) => entry.id === id);
    if (item && !item.read) {
      setInbox((current) => current && applyRead(current, id));
      markRead(id).catch(() => load());
    }
  };
  const claim = async (id: number) => {
    if (pending !== undefined) return;
    const key = retryKeys.current.get(id) ?? crypto.randomUUID();
    retryKeys.current.set(id, key);
    setPending(id); setNotice(undefined);
    try {
      const result = await claimChips(id, key);
      retryKeys.current.delete(id);
      setInbox((current) => current && applyClaim(current, id));
      setNotice({ id, ok: true, text: `${formatChips(result.amount)}칩을 받았어요. 잔액 ${formatChips(result.balanceAfter)}칩` });
    } catch (error) {
      if (error instanceof ApiError) {
        retryKeys.current.delete(id);
        if (error.code === 'ALREADY_CLAIMED') { setInbox((current) => current && applyClaim(current, id)); }
        setNotice({ id, ok: false, text: error.message });
      } else {
        setNotice({ id, ok: false, text: '받기 결과를 확인하지 못했어요. 다시 누르면 같은 요청으로 확인해요.' });
      }
    } finally { setPending(undefined); }
  };

  const unread = inbox?.unread ?? 0;
  return <div className="inbox" ref={root}>
    <button type="button" className="inbox-button" aria-expanded={open} aria-haspopup="dialog" onClick={toggle}
      aria-label={unread ? `메시지함, 안 읽은 메시지 ${unread}개` : '메시지함'}>
      <span aria-hidden="true">✉</span>
      {unread > 0 && <span className="inbox-badge" aria-hidden="true">{unread > 99 ? '99+' : unread}</span>}
    </button>
    {open && <section className="inbox-panel" role="dialog" aria-label="메시지함">
      <header><h2>메시지함</h2>{inbox && inbox.unclaimed > 0 && <p className="inbox-note">받지 않은 칩 선물 {inbox.unclaimed}개</p>}</header>
      {!inbox && <p className="muted">불러오는 중</p>}
      {inbox && !inbox.items.length && <p className="muted">받은 메시지가 없어요.</p>}
      {inbox && inbox.items.length > 0 && <ul>{inbox.items.map((item) => <li key={item.id} className={item.read ? 'read' : 'unread'}>
        <button type="button" className="inbox-item" aria-expanded={expanded === item.id} onClick={() => expand(item.id)}>
          <span className="inbox-title">{!item.read && <span className="inbox-dot" aria-label="안 읽음" />}{item.title}</span>
          <span className="inbox-meta">{time(item.createdAt)}{item.chips > 0 && ` · 칩 ${formatChips(item.chips)}${item.claimed ? ' 받음' : ''}`}</span>
        </button>
        {expanded === item.id && <div className="inbox-body">
          <p>{item.body}</p>
          {item.chips > 0 && !item.claimed && <button type="button" className="primary" disabled={pending !== undefined} onClick={() => void claim(item.id)}>
            {pending === item.id ? '받는 중…' : `${formatChips(item.chips)}칩 받기`}</button>}
          {notice?.id === item.id && <p className={notice.ok ? 'form-ok' : 'form-error'} role={notice.ok ? 'status' : 'alert'}>{notice.text}</p>}
        </div>}
      </li>)}</ul>}
      {inbox && inbox.total > inbox.items.length && <p className="muted inbox-more">최근 {inbox.items.length}개만 보여요.</p>}
    </section>}
  </div>;
}
