import { useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { changeStatus, member, STATUS_LABELS, statusReasonError } from './api';
import type { Member, MemberStatus, StatusCommand } from './api';

/**
 * 회원 정지·정지 해제·탈퇴 처리. 정지와 탈퇴는 그 회원의 로그인을 바로 끊고, 탈퇴는 되돌릴 수 없다.
 * 결과가 불명확하면 폼을 잠그고 같은 명령·요청 ID로만 재시도한다.
 */
export function StatusEditor({ user, onSaved }: { user: Member; onSaved: (user: Member) => void }) {
  const [reason, setReason] = useState('');
  const [confirmed, setConfirmed] = useState<MemberStatus>();
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<StatusCommand>();
  const [message, setMessage] = useState('');
  const [saved, setSaved] = useState(false);
  const locked = pending || Boolean(uncertain);
  const run = async (command: StatusCommand) => {
    if (pending) return;
    setPending(true); setMessage(''); setSaved(false);
    try {
      const result = await changeStatus(user.id, command);
      setUncertain(undefined); setConfirmed(undefined); setReason(''); setSaved(true);
      setMessage(`${STATUS_LABELS[result.statusBefore] ?? result.statusBefore} → ${STATUS_LABELS[result.statusAfter] ?? result.statusAfter}로 바꿨어요.`);
      try { onSaved(await member(user.id)); }
      catch { setMessage((previous) => previous + ' · 최신 정보 조회에 실패했습니다. 회원을 다시 조회해 주세요.'); }
    } catch (error) {
      if (error instanceof ApiError) { setUncertain(undefined); setConfirmed(undefined); setMessage(error.message); }
      else { setUncertain(command); setMessage('처리 결과를 아직 확인하지 못했어요. 같은 요청 확인·재시도로 결과를 확인해 주세요.'); }
    } finally { setPending(false); }
  };
  // 두 번 누르게 해 실수로 정지·탈퇴하지 않게 한다. 첫 번째 누르면 확인 문구로 바뀐다.
  const press = (status: MemberStatus) => {
    if (locked) return;
    const problem = statusReasonError(reason);
    if (problem) { setMessage(problem); setSaved(false); return; }
    if (confirmed !== status) { setConfirmed(status); setMessage(''); return; }
    void run({ requestId: crypto.randomUUID(), status, reason: reason.trim() });
  };
  const button = (status: MemberStatus, label: string, warn: string) =>
    <button type="button" className={confirmed === status ? 'danger' : 'cancel'} disabled={locked} onClick={() => press(status)}>
      {confirmed === status ? warn : label}</button>;

  if (user.status === 'WITHDRAWN') return <section className="admin-adjust"><h3>회원 상태</h3>
    <p>탈퇴한 회원이에요{user.withdrawn_at ? ` (${user.withdrawn_at.slice(0, 16)})` : ''}. 되돌릴 수 없어요.</p>
    {user.status_reason && <p className="admin-note">처리 @{user.status_admin_login_id} · 사유: {user.status_reason}</p>}
  </section>;
  return <section className="admin-adjust">
    <h3>회원 상태</h3>
    <p>지금 상태: <strong>{STATUS_LABELS[user.status] ?? user.status}</strong></p>
    {user.status_reason && <p className="admin-note">마지막 변경 @{user.status_admin_login_id} · 사유: {user.status_reason}</p>}
    {user.role === 'ADMIN' ? <p className="admin-note">관리자 계정은 정지하거나 탈퇴시킬 수 없어요.</p> : <>
      <label className="field">사유<textarea value={reason} maxLength={300} disabled={locked} onChange={(e) => { setReason(e.target.value); setConfirmed(undefined); }} placeholder="예: 도배 신고 확인" /></label>
      <div className="admin-tabs">
        {user.status === 'ACTIVE' ? button('SUSPENDED', '정지', '한 번 더 누르면 정지') : button('ACTIVE', '정지 풀기', '한 번 더 누르면 정지 풀기')}
        {button('WITHDRAWN', '탈퇴 처리', '한 번 더 누르면 탈퇴(되돌릴 수 없음)')}
      </div>
      {uncertain && <button className="primary" type="button" disabled={pending} onClick={() => void run(uncertain)}>같은 요청 확인·재시도</button>}
      <p className="admin-note">정지하면 바로 로그아웃되고 로그인할 때 정지 안내를 받아요. 진행 중인 게임이나 포커 자리가 있으면 바꿀 수 없어요.</p>
    </>}
    {message && <p role={saved ? 'status' : 'alert'} className="message">{message}</p>}
  </section>;
}
