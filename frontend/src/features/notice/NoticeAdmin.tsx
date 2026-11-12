import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { ApiError } from '../../shared/api/client';
import { adminNotices, closeNotice, createNotice, localToIso } from './api';
import type { AdminNotice } from './api';

const MAX_BODY = 200;
const time = (value: string | null) => value ? new Date(value).toLocaleString('ko-KR', { timeZone: 'Asia/Seoul', dateStyle: 'short', timeStyle: 'short' }) : '—';
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '처리하지 못했어요. 잠시 뒤 다시 해 주세요.';
/** datetime-local 기본값: 지금부터 3시간 뒤(브라우저 시각, 분 단위). */
function inHours(hours: number) {
  const at = new Date(Date.now() + hours * 3600_000);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())}T${pad(at.getHours())}:${pad(at.getMinutes())}`;
}
function state(row: AdminNotice) {
  if (row.showing) return { label: '지금 보이는 중', className: 'badge' };
  if (row.closedAt) return { label: '내림', className: 'badge closed' };
  if (new Date(row.endsAt).getTime() <= Date.now()) return { label: '기간 끝남', className: 'badge closed' };
  if (new Date(row.startsAt).getTime() > Date.now()) return { label: '시작 전', className: 'badge pending' };
  return { label: '다른 공지에 가려짐', className: 'badge pending' };
}

/** 관리자 화면 "공지" 탭: 화면 위 공지 띠를 올리고 내린다. */
export function NoticeAdmin() {
  const [rows, setRows] = useState<AdminNotice[]>();
  const [body, setBody] = useState('');
  const [startsAt, setStartsAt] = useState('');
  const [endsAt, setEndsAt] = useState(() => inHours(3));
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [done, setDone] = useState(false);
  const [version, setVersion] = useState(0);
  const [requestId, setRequestId] = useState(() => crypto.randomUUID());
  useEffect(() => {
    const controller = new AbortController();
    adminNotices(controller.signal).then(setRows, (error) => { if (!controller.signal.aborted) { setDone(false); setMessage(errorText(error)); } });
    return () => controller.abort();
  }, [version]);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const text = body.trim();
    const end = localToIso(endsAt);
    const start = startsAt ? localToIso(startsAt) : undefined;
    if (!text || text.length > MAX_BODY) { setDone(false); setMessage(`공지는 1~${MAX_BODY}자로 적어 주세요.`); return; }
    if (!end || start === null) { setDone(false); setMessage('시각을 확인해 주세요.'); return; }
    setBusy(true); setMessage('');
    try {
      await createNotice({ requestId, body: text, endsAt: end, ...(start ? { startsAt: start } : {}) });
      setBody(''); setStartsAt(''); setEndsAt(inHours(3)); setRequestId(crypto.randomUUID());
      setDone(true); setMessage('공지를 올렸어요.'); setVersion((n) => n + 1);
    } catch (error) { setDone(false); setMessage(errorText(error)); }
    finally { setBusy(false); }
  };
  const close = async (id: number) => {
    setBusy(true); setMessage('');
    try { await closeNotice(id, crypto.randomUUID()); setDone(true); setMessage('공지를 내렸어요.'); setVersion((n) => n + 1); }
    catch (error) { setDone(false); setMessage(errorText(error)); }
    finally { setBusy(false); }
  };

  return <>
    <p className="admin-note">모든 화면 맨 위에 띠로 보여요(로그인 전에도). 기간 안의 공지 중 가장 늦게 시작한 하나만 보이고, 회원이 닫으면 그 공지는 다시 안 떠요. 30일까지 걸 수 있어요.</p>
    <form className="notice-form" onSubmit={(event) => void submit(event)}>
      <label htmlFor="notice-body">공지 내용 ({body.trim().length}/{MAX_BODY})</label>
      <textarea id="notice-body" rows={2} maxLength={MAX_BODY} value={body} onChange={(event) => setBody(event.target.value)}
        placeholder="예: 오늘 밤 11시부터 10분 동안 서버 점검이 있어요." />
      <div className="notice-times">
        <label htmlFor="notice-start">시작 (비우면 지금)<input id="notice-start" type="datetime-local" value={startsAt} onChange={(event) => setStartsAt(event.target.value)} /></label>
        <label htmlFor="notice-end">끝<input id="notice-end" type="datetime-local" required value={endsAt} onChange={(event) => setEndsAt(event.target.value)} /></label>
      </div>
      <button type="submit" className="primary" disabled={busy}>공지 올리기</button>
    </form>
    {message && <p className={done ? 'admin-note' : 'message'} role="status">{message}</p>}
    {!rows && !message && <p className="admin-note">불러오는 중…</p>}
    {rows && (rows.length ? <ul className="admin-inquiries">{rows.map((row) => { const tag = state(row); return <li key={row.id}>
      <p className="inquiry-head"><strong>#{row.id} {row.body}</strong><span className={tag.className}>{tag.label}</span></p>
      <p className="admin-note">{time(row.startsAt)} ~ {time(row.endsAt)} · 올린 사람 @{row.createdBy}{row.closedAt ? ` · 내린 사람 @${row.closedBy ?? '?'} (${time(row.closedAt)})` : ''}</p>
      {!row.closedAt && new Date(row.endsAt).getTime() > Date.now() && <button type="button" className="cancel" disabled={busy} onClick={() => void close(row.id)}>내리기</button>}
    </li>; })}</ul> : <p>올린 공지가 없어요.</p>)}
  </>;
}
