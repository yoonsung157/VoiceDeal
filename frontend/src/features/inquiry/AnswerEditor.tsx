import { useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { answer, answerError } from './api';
import type { AnswerCommand } from './api';

/** 문의 하나에 답하거나 답변을 고친다. 저장하면 회원 메시지함에 알림이 간다. 결과가 불명확하면 같은 요청 ID로만 재시도한다. */
export function AnswerEditor({ id, initial, onSaved }: { id: number; initial: string; onSaved: () => void }) {
  const [text, setText] = useState(initial);
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<AnswerCommand>();
  const [message, setMessage] = useState('');
  const [saved, setSaved] = useState(false);
  const locked = pending || Boolean(uncertain);
  const run = async (command: AnswerCommand) => {
    if (pending) return;
    setPending(true); setMessage(''); setSaved(false);
    try {
      const result = await answer(id, command);
      setUncertain(undefined); setSaved(true);
      setMessage(result.messageId ? '답변을 저장하고 메시지함으로 알렸어요.' : '답변을 저장했어요(탈퇴 회원이라 메시지는 보내지 않았어요).');
      onSaved();
    } catch (error) {
      if (error instanceof ApiError) { setUncertain(undefined); setMessage(error.message); }
      else { setUncertain(command); setMessage('처리 결과를 아직 확인하지 못했어요. 같은 요청 확인·재시도를 눌러 주세요.'); }
    } finally { setPending(false); }
  };
  return <form className="inquiry-answer-form" onSubmit={(event) => {
    event.preventDefault();
    if (locked) return;
    const problem = answerError(text);
    if (problem) { setMessage(problem); setSaved(false); return; }
    void run({ requestId: crypto.randomUUID(), answer: text.trim() });
  }}>
    <label className="field">{initial ? '답변 고치기' : '답변'}<textarea value={text} maxLength={1000} disabled={locked} onChange={(e) => setText(e.target.value)} /></label>
    <button className="primary" disabled={locked}>{initial ? '답변 고치기' : '답변 보내기'}</button>
    {uncertain && <button className="primary" type="button" disabled={pending} onClick={() => void run(uncertain)}>같은 요청 확인·재시도</button>}
    {message && <p role={saved ? 'status' : 'alert'} className={saved ? 'notice' : 'message'}>{message}</p>}
  </form>;
}
