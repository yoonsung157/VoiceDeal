import { useEffect, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { messageError, sendMessage } from './api';
import type { MessageCommand } from './api';

const chips = (value: number) => value.toLocaleString('ko-KR');
/**
 * 결과를 모르는 보내기 요청은 이 탭이 닫힐 때까지 기억한다. 예전에는 화면 상태에만 있어 새로고침하면 사라지고,
 * 다시 보내면 새 요청 ID라 "전체에게 칩 보내기"가 두 번 갈 수 있었다(2026-11-11 점검 ⑫).
 */
const PENDING_KEY = 'voicedeal.admin.pendingMessage';
function loadPending(): MessageCommand | undefined {
  try {
    const raw = sessionStorage.getItem(PENDING_KEY);
    return raw ? JSON.parse(raw) as MessageCommand : undefined;
  } catch { return undefined; }
}
function savePending(command: MessageCommand | undefined) {
  try {
    if (command) sessionStorage.setItem(PENDING_KEY, JSON.stringify(command));
    else sessionStorage.removeItem(PENDING_KEY);
  } catch { /* 저장 못 해도 이 화면에서는 기억한다. */ }
}
/** 회원 한 명 또는 활성 회원 전체에게 메시지(와 칩)를 보낸다. 결과가 불명확하면 같은 요청 ID로만 재시도한다. */
export function MessageComposer({ initialUserId, onSent }: { initialUserId?: number; onSent: () => void }) {
  const [everyone, setEveryone] = useState(false);
  const [target, setTarget] = useState(initialUserId ? String(initialUserId) : '');
  const [title, setTitle] = useState('');
  const [body, setBody] = useState('');
  const [amount, setAmount] = useState('0');
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<MessageCommand | undefined>(loadPending);
  const [message, setMessage] = useState(() => loadPending()
    ? '새로고침 전에 보낸 요청의 결과를 아직 확인하지 못했어요. 같은 요청 확인·재시도를 눌러 주세요(두 번 가지 않아요).' : '');
  useEffect(() => { savePending(uncertain); }, [uncertain]);
  const [sent, setSent] = useState(false);
  const locked = pending || Boolean(uncertain);
  const run = async (command: MessageCommand) => {
    if (pending) return;
    setPending(true); setMessage(''); setSent(false);
    try {
      const result = await sendMessage(command);
      setUncertain(undefined); setTitle(''); setBody(''); setAmount('0'); setSent(true);
      setMessage(`보냄: ${result.audience === 'ALL' ? '전체' : '회원 ' + String(command.userId)} ${chips(result.recipients)}명`
        + (result.chips ? ` · 칩 ${chips(result.chips)}개씩(받기를 눌러야 지급)` : ''));
      onSent();
    } catch (error) {
      if (error instanceof ApiError) { setUncertain(undefined); setMessage(error.message); }
      else { setUncertain(command); setMessage('처리 결과를 아직 확인하지 못했어요. 같은 요청 확인·재시도로 결과를 확인해 주세요.'); }
    } finally { setPending(false); }
  };
  const problem = messageError(target, everyone, title, body, amount);
  return <form className="admin-adjust" onSubmit={(event) => {
    event.preventDefault();
    if (locked) return;
    if (problem) { setMessage(problem); setSent(false); return; }
    void run({ requestId: crypto.randomUUID(), userId: everyone ? null : Number(target), title: title.trim(), body: body.trim(), chips: Number(amount) });
  }}>
    <h3>메시지 보내기</h3>
    <fieldset className="admin-audience" disabled={locked}>
      <legend>받는 사람</legend>
      <label><input type="radio" name="audience" checked={!everyone} onChange={() => setEveryone(false)} />회원 한 명</label>
      <label><input type="radio" name="audience" checked={everyone} onChange={() => setEveryone(true)} />활성 회원 전체</label>
    </fieldset>
    {!everyone && <label className="field">회원 번호<input inputMode="numeric" value={target} disabled={locked} onChange={(e) => setTarget(e.target.value)} placeholder="회원 관리에서 번호 확인" /></label>}
    <label className="field">제목<input value={title} maxLength={60} disabled={locked} onChange={(e) => setTitle(e.target.value)} placeholder="예: 출석 이벤트 보상" /></label>
    <label className="field">내용<textarea value={body} maxLength={1000} disabled={locked} onChange={(e) => setBody(e.target.value)} /></label>
    <label className="field">함께 보낼 칩 (0이면 메시지만)<input inputMode="numeric" value={amount} disabled={locked} onChange={(e) => setAmount(e.target.value)} /></label>
    {!problem && <p>{everyone ? '활성 회원 전체' : `회원 ${target}`}에게 {Number(amount) ? `칩 ${chips(Number(amount))}개를 붙여` : '메시지만'} 보냅니다.</p>}
    <button className="primary" disabled={locked}>보내기</button>
    {uncertain && <button className="primary" type="button" disabled={pending} onClick={() => void run(uncertain)}>같은 요청 확인·재시도</button>}
    {message && <p role={sent ? 'status' : 'alert'} className="message">{message}</p>}
    <p className="admin-note">칩은 회원이 메시지함에서 받기를 누를 때 잔액에 들어가요. 전체 발송은 지금 활성인 회원에게만 가요.</p>
  </form>;
}
