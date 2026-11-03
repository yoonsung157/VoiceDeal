import { useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { grantTopUps, member, TOP_UP_BONUS_MAX, topUpBonusError } from './api';
import type { Member, TopUpBonusCommand } from './api';

/**
 * 그 회원에게 오늘(한국 시간)만 무료 충전 횟수를 더 준다. 한국 시간 0시에는 기본 4번으로 돌아간다.
 * 결과가 불명확하면 폼을 잠그고 같은 명령·요청 ID로만 재시도한다.
 */
export function TopUpBonusEditor({ user, onSaved }: { user: Member; onSaved: (user: Member) => void }) {
  const [extra, setExtra] = useState('1');
  const [reason, setReason] = useState('');
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<TopUpBonusCommand>();
  const [message, setMessage] = useState('');
  const [saved, setSaved] = useState(false);
  const locked = pending || Boolean(uncertain);
  const run = async (command: TopUpBonusCommand) => {
    if (pending) return;
    setPending(true); setMessage(''); setSaved(false);
    try {
      const result = await grantTopUps(user.id, command);
      setUncertain(undefined); setReason(''); setSaved(true);
      setMessage(`오늘 무료 충전을 ${result.extra}번 더 줬어요. 오늘 ${result.usedToday}/${result.limitToday}번 사용.`);
      try { onSaved(await member(user.id)); }
      catch { setMessage((previous) => previous + ' · 최신 정보 조회에 실패했습니다. 회원을 다시 조회해 주세요.'); }
    } catch (error) {
      if (error instanceof ApiError) { setUncertain(undefined); setMessage(error.message); }
      else { setUncertain(command); setMessage('처리 결과를 아직 확인하지 못했어요. 같은 요청 확인·재시도로 결과를 확인해 주세요.'); }
    } finally { setPending(false); }
  };
  const submit = () => {
    if (locked) return;
    const problem = topUpBonusError(extra, reason);
    if (problem) { setMessage(problem); setSaved(false); return; }
    void run({ requestId: crypto.randomUUID(), extra: Number(extra), reason: reason.trim() });
  };

  const used = user.top_up_used_today, limit = user.top_up_limit_today;
  return <section className="admin-adjust">
    <h3>무료 충전 횟수</h3>
    {used != null && limit != null && <p>오늘 <strong>{used}/{limit}번</strong> 사용{limit > 4 ? ` (기본 4번 + 오늘 ${limit - 4}번 추가)` : ''}</p>}
    <label className="field">오늘 더 줄 횟수<input type="number" min={1} max={TOP_UP_BONUS_MAX} step={1} value={extra} disabled={locked} onChange={(e) => setExtra(e.target.value)} /></label>
    <label className="field">사유<textarea value={reason} maxLength={300} disabled={locked} onChange={(e) => setReason(e.target.value)} placeholder="예: 이벤트 보상" /></label>
    <button className="primary" type="button" disabled={locked} onClick={submit}>오늘 충전 횟수 더 주기</button>
    {uncertain && <button className="primary" type="button" disabled={pending} onClick={() => void run(uncertain)}>같은 요청 확인·재시도</button>}
    <p className="admin-note">오늘(한국 시간)만 적용되고 0시에 기본 4번으로 돌아가요. 충전 조건(잔액 100칩 미만, 진행 중인 게임 없음)은 그대로예요.</p>
    {message && <p role={saved ? 'status' : 'alert'} className="message">{message}</p>}
  </section>;
}
