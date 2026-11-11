import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { watchChanges } from '../sevenPoker/socket';
import { charCount, chatSocketUrl, chatTime, deleteChat, getChat, isChatChange, MAX_LENGTH, sendChat } from './api';
import type { ChatMessage } from './api';
import { NameTag } from '../../shared/ui/NameTag';
import { useGrowSound } from '../../shared/sound/useSound';

/**
 * 게임 화면 채팅(2026-11-03 사용자 결정). 왼쪽 가운데에 붙은 반투명 말풍선 아이콘을 누르면 채팅창이 화면 절반만큼 열린다
 * (넓은 화면은 왼쪽 절반, 휴대폰은 아래 절반). 닫혀 있는 동안 온 다른 사람의 메시지는 아이콘에 숫자로 보여 준다.
 */
export function GameChat({ channel, title }: { channel: string; title: string }) {
  const [open, setOpen] = useState(false);
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [canModerate, setCanModerate] = useState(false);
  const [text, setText] = useState('');
  const [error, setError] = useState('');
  const [sending, setSending] = useState(false);
  const [seen, setSeen] = useState<number | null>(null);
  const list = useRef<HTMLOListElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const generation = useRef(0);

  const refresh = useCallback(async () => {
    const gen = generation.current;
    try {
      const page = await getChat(channel);
      if (gen !== generation.current) return;
      setMessages(page.messages);
      setCanModerate(page.canModerate);
      // 처음 읽은 것은 이미 본 것으로 친다(들어오자마자 숫자가 뜨지 않게).
      setSeen((current) => current ?? page.messages.at(-1)?.id ?? 0);
    } catch {
      // 채팅을 못 읽어도 게임은 계속한다. 다음 알림 때 다시 읽는다.
    }
  }, [channel]);

  useEffect(() => {
    setMessages([]); setSeen(null); setError('');
    const stop = watchChanges({
      roomId: null, url: chatSocketUrl(channel, window.location), relevant: (data) => isChatChange(data, channel),
      onChange: () => { void refresh(); },
    });
    return () => { generation.current++; stop(); };
  }, [channel, refresh]);

  const lastId = messages.at(-1)?.id ?? 0;
  // 열려 있으면 모두 본 것이다.
  useEffect(() => { if (open) setSeen(lastId); }, [open, lastId]);
  const unread = seen === null ? 0 : messages.filter((m) => m.id > seen && !m.mine).length;
  useGrowSound(open ? 0 : unread, 'chatPop');

  // 새 메시지가 오면 맨 아래로 내린다.
  useEffect(() => {
    if (open && list.current) list.current.scrollTop = list.current.scrollHeight;
  }, [open, lastId]);

  useEffect(() => {
    if (!open) return;
    input.current?.focus();
    const onKey = (event: KeyboardEvent) => { if (event.key === 'Escape') setOpen(false); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open]);

  const count = charCount(text);
  const send = async () => {
    if (sending || count === 0 || count > MAX_LENGTH) return;
    setSending(true); setError('');
    try {
      await sendChat(channel, text);
      setText('');
      void refresh();
    } catch (e) {
      setError(e instanceof ApiError ? e.message : '보내지 못했어요. 잠시 뒤 다시 보내 주세요.');
    } finally {
      setSending(false);
      input.current?.focus();
    }
  };

  const remove = async (id: number) => {
    try { await deleteChat(id); void refresh(); } catch (e) { setError(e instanceof ApiError ? e.message : '지우지 못했어요.'); }
  };

  return <>
    <button type="button" className={`chat-fab${open ? ' open' : ''}`} aria-label={`채팅 ${open ? '닫기' : '열기'}${unread ? `, 새 메시지 ${unread}개` : ''}`}
      aria-expanded={open} aria-controls="game-chat" onClick={() => setOpen((v) => !v)}>
      <svg viewBox="0 0 24 24" aria-hidden="true">
        <path d="M5 3h14a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3h-8l-5 4v-4H5a3 3 0 0 1-3-3V6a3 3 0 0 1 3-3z" />
        <circle cx="8" cy="10" r="1.4" className="chat-dot" /><circle cx="12" cy="10" r="1.4" className="chat-dot" /><circle cx="16" cy="10" r="1.4" className="chat-dot" />
      </svg>
      {unread > 0 && !open && <span className="chat-badge">{unread > 99 ? '99+' : unread}</span>}
    </button>
    {open && <section id="game-chat" className="chat-panel" aria-label={`${title} 채팅`}>
      <header className="chat-head">
        <p><b>채팅</b> · {title}</p>
        <button type="button" className="chat-close" aria-label="채팅 닫기" onClick={() => setOpen(false)}>×</button>
      </header>
      <ol className="chat-list" ref={list} aria-live="polite">
        {messages.length === 0 && <li className="chat-empty">아직 채팅이 없어요. 먼저 인사해 보세요!</li>}
        {messages.map((m) => <li key={m.id} className={`chat-message${m.mine ? ' mine' : ''}`}>
          <span className="chat-meta"><b className={m.admin ? 'chat-admin' : undefined}><NameTag name={m.nickname} frame={m.nameFrame} color={m.nameColor} />{m.admin ? ' (관리자)' : ''}</b> <time dateTime={m.createdAt}>{chatTime(m.createdAt)}</time>
            {canModerate && <button type="button" className="chat-delete" onClick={() => void remove(m.id)} aria-label={`${m.nickname}의 메시지 지우기`}>지우기</button>}</span>
          <span className="chat-body">{m.body}</span>
        </li>)}
      </ol>
      <form className="chat-form" onSubmit={(event) => { event.preventDefault(); void send(); }}>
        <input ref={input} value={text} maxLength={MAX_LENGTH * 2} placeholder="메시지 입력 (Enter로 보내기)" aria-label="채팅 메시지"
          onChange={(event) => setText(event.target.value)} />
        <button type="submit" className="primary" disabled={sending || count === 0 || count > MAX_LENGTH}>보내기</button>
      </form>
      <p className={`chat-note${error || count > MAX_LENGTH ? ' error' : ''}`} role="status">
        {error || (count > MAX_LENGTH ? `200자까지 보낼 수 있어요 (${count}자)` : count > 150 ? `${count}/200자` : '같은 게임을 보는 사람들과 채팅해요 · 욕설·광고는 관리자가 지울 수 있어요')}</p>
    </section>}
  </>;
}
