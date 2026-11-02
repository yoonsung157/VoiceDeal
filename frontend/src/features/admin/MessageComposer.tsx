import { useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { messageError, sendMessage } from './api';
import type { MessageCommand } from './api';

const chips = (value: number) => value.toLocaleString('ko-KR');
/** 회원 한 명 또는 활성 회원 전체에게 메시지(와 칩)를 보낸다. 결과가 불명확하면 같은 요청 ID로만 재시도한다. */
export function MessageComposer({ initialUserId, onSent }: { initialUserId?: number; onSent: () => void }) {
  const [everyone, setEveryone] = useState(false);
  const [target, setTarget] = useState(initialUserId ? String(initialUserId) : '');
  const [title, setTitle] = useState('');
  const [body, setBody] = useState('');
  const [amount, setAmount] = useState('0');
  const [confirmed, setConfirmed] = useState(false);
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<MessageCommand>();
  const [message, setMessage] = useState('');
  const [sent, setSent] = useState(false);
  const locked = pending || Boolean(uncertain);
  const edit = (apply: () => void) => { apply(); setConfirmed(false); };
  const run = async (command: MessageCommand) => {
    if (pending) return;
    setPending(true); setMessage(''); setSent(false);
    try {
      const result = await sendMessage(command);
      setUncertain(undefined); setConfirmed(false); setTitle(''); setBody(''); setAmount('0'); setSent(true);
      setMessage(`보냄: ${result.audience === 'ALL' ? '전체' : '회원 ' + String(command.userId)} ${chips(result.recipients)}명`
        + (result.chips ? ` · 칩 ${chips(result.chips)}개씩(받기를 눌러야 지급)` : ''));
      onSent();
    } catch (error) {
      if (error instanceof ApiError) { setUncertain(undefined); setConfirmed(false); setMessage(error.message); }
      else { setUncertain(command); setMessage('처리 결과를 아직 확인하지 못했어요. 같은 요청 확인·재시도로 결과를 확인해 주세요.'); }
    } finally { setPending(false); }
  };
  const problem = messageError(target, everyone, title, body, amount);
  return <form className="admin-adjust" onSubmit={(event) => {
    event.preventDefault();
    if (locked) return;
    if (problem) { setMessage(problem); setSent(false); return; }
    if (!confirmed) { setMessage('받는 사람과 칩 확인에 체크해 주세요.'); return; }
    void run({ requestId: crypto.randomUUID(), userId: everyone ? null : Number(target), title: title.trim(), body: body.trim(), chips: Number(amount) });
  }}>
    <h3>메시지 보내기</h3>
    <fieldset className="admin-audience" disabled={locked}>
      <legend>받는 사람</legend>
      <label><input type="radio" name="audience" checked={!everyone} onChange={() => edit(() => setEveryone(false))} />회원 한 명</label>
      <label><input type="radio" name="audience" checked={everyone} onChange={() => edit(() => setEveryone(true))} />활성 회원 전체</label>
    </fieldset>
    {!everyone && <label className="field">회원 번호<input inputMode="numeric" value={target} disabled={locked} onChange={(e) => edit(() => setTarget(e.target.value))} placeholder="회원 관리에서 번호 확인" /></label>}
    <label className="field">제목<input value={title} maxLength={60} disabled={locked} onChange={(e) => edit(() => setTitle(e.target.value))} placeholder="예: 출석 이벤트 보상" /></label>
    <label className="field">내용<textarea value={body} maxLength={1000} disabled={locked} onChange={(e) => edit(() => setBody(e.target.value))} /></label>
    <label className="field">함께 보낼 칩 (0이면 메시지만)<input inputMode="numeric" value={amount} disabled={locked} onChange={(e) => edit(() => setAmount(e.target.value))} /></label>
    {!problem && <p>{everyone ? '활성 회원 전체' : `회원 ${target}`}에게 {Number(amount) ? `칩 ${chips(Number(amount))}개를 붙여` : '메시지만'} 보냅니다.</p>}
    <label className="admin-confirm"><input type="checkbox" checked={confirmed} disabled={locked} onChange={(e) => setConfirmed(e.target.checked)} />받는 사람·내용·칩을 확인했습니다.</label>
    <button className="primary" disabled={locked}>보내기</button>
    {uncertain && <button className="primary" type="button" disabled={pending} onClick={() => void run(uncertain)}>같은 요청 확인·재시도</button>}
    {message && <p role={sent ? 'status' : 'alert'} className="message">{message}</p>}
    <p className="admin-note">칩은 회원이 메시지함에서 받기를 누를 때 잔액에 들어가요. 전체 발송은 지금 활성인 회원에게만 가요.</p>
  </form>;
}
