import { useEffect, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { onServerBack } from '../../shared/api/serverBack';
import { MAX_OPEN, ask, askError, myInquiries } from './api';
import type { AskCommand, MyInquiries } from './api';

const time = (value: string | null) => {
  const date = new Date(String(value));
  return Number.isNaN(date.valueOf()) ? '' : date.toLocaleString('ko-KR', { timeZone: 'Asia/Seoul' });
};

/** 마이페이지의 문의하기와 내 문의 목록. 답변이 오면 상단 메시지함에도 알림 메시지가 온다. */
export function InquiryPanel() {
  const [list, setList] = useState<MyInquiries>();
  const [page, setPage] = useState(0);
  const [version, setVersion] = useState(0);
  const [title, setTitle] = useState('');
  const [body, setBody] = useState('');
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<AskCommand>();
  const [message, setMessage] = useState('');
  const [sent, setSent] = useState(false);
  const [loadError, setLoadError] = useState('');
  const locked = pending || Boolean(uncertain);
  const full = list !== undefined && list.open >= MAX_OPEN;

  useEffect(() => {
    const controller = new AbortController(); let active = true;
    setLoadError('');
    myInquiries(page, controller.signal).then((result) => { if (active) setList(result); })
      .catch((error: unknown) => { if (active) setLoadError(error instanceof Error ? error.message : '문의를 불러오지 못했어요.'); });
    return () => { active = false; controller.abort(); };
  }, [page, version]);
  // 배포·재시작 중이라 못 불러왔으면 서버가 돌아올 때 다시 부른다.
  useEffect(() => loadError ? onServerBack(() => setVersion((n) => n + 1)) : undefined, [loadError]);

  // 결과가 불명확하면 같은 요청 ID로만 다시 보내 문의가 두 번 생기지 않게 한다.
  const run = async (command: AskCommand) => {
    if (pending) return;
    setPending(true); setMessage(''); setSent(false);
    try {
      await ask(command);
      setUncertain(undefined); setTitle(''); setBody(''); setSent(true);
      setMessage('문의를 남겼어요. 답변이 오면 메시지함으로도 알려 드려요.');
      setPage(0); setVersion((v) => v + 1);
    } catch (error) {
      if (error instanceof ApiError) { setUncertain(undefined); setMessage(error.message); }
      else { setUncertain(command); setMessage('처리 결과를 아직 확인하지 못했어요. 같은 문의 확인·재시도를 눌러 주세요.'); }
    } finally { setPending(false); }
  };

  return <section className="account-panel inquiry-panel" aria-labelledby="inquiry-title">
    <div className="account-heading"><div><p className="eyebrow">SUPPORT</p><h2 id="inquiry-title">문의하기</h2></div></div>
    <form className="auth-form" onSubmit={(event) => {
      event.preventDefault();
      if (locked || full) return;
      const problem = askError(title, body);
      if (problem) { setMessage(problem); setSent(false); return; }
      void run({ requestId: crypto.randomUUID(), title: title.trim(), body: body.trim() });
    }}>
      <label className="field">제목<input value={title} maxLength={60} disabled={locked || full} onChange={(e) => setTitle(e.target.value)} placeholder="예: 칩 충전이 안 돼요" /></label>
      <label className="field">내용<textarea value={body} maxLength={1000} disabled={locked || full} onChange={(e) => setBody(e.target.value)} /></label>
      <button className="primary" disabled={locked || full}>문의 남기기</button>
      {uncertain && <button className="primary" type="button" disabled={pending} onClick={() => void run(uncertain)}>같은 문의 확인·재시도</button>}
      {full && !message && <p className="notice">답변을 기다리는 문의가 {MAX_OPEN}개 있어요. 답변을 받은 뒤 다시 남겨 주세요.</p>}
      {message && <p role={sent ? 'status' : 'alert'} className={sent ? 'notice' : 'message'}>{message}</p>}
    </form>
    <h3>내 문의</h3>
    {loadError && <p role="alert" className="message">{loadError}</p>}
    {/* 불러오는 동안에도 안내 한 줄 자리를 두어, 목록이 들어올 때 갑자기 줄이 생기지 않게 한다. */}
    {!list && !loadError && <p className="account-meta" role="status">문의 기록을 불러오는 중</p>}
    {list && !list.items.length && <p className="account-meta">남긴 문의가 없어요.</p>}
    {list && list.items.length > 0 && <ul className="inquiry-list">{list.items.map((item) => <li key={item.id}>
      <p className="inquiry-head"><strong>{item.title}</strong><span className={item.answer ? 'badge' : item.ignoredAt ? 'badge closed' : 'badge pending'}>{item.answer ? '답변 완료' : item.ignoredAt ? '닫힘' : '답변 대기'}</span></p>
      <p className="account-meta">{time(item.createdAt)}</p>
      <p className="inquiry-body">{item.body}</p>
      {!item.answer && item.ignoredAt && <p className="account-meta">관리자가 답변 없이 닫은 문의예요. 답변 대기 개수에는 세지 않아요.</p>}
      {item.answer && <div className="inquiry-answer"><p className="account-meta">관리자 답변 · {time(item.answeredAt)}</p><p className="inquiry-body">{item.answer}</p></div>}
    </li>)}</ul>}
    {list && list.total > list.pageSize && <div className="admin-pagination">
      <button type="button" className="cancel" disabled={page === 0} onClick={() => setPage(page - 1)}>이전</button>
      <span>{page + 1}페이지 · 총 {list.total}건</span>
      <button type="button" className="cancel" disabled={(page + 1) * list.pageSize >= list.total} onClick={() => setPage(page + 1)}>다음</button>
    </div>}
  </section>;
}
