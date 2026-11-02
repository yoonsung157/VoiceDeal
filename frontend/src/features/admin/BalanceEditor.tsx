import { useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { balanceError, changeBalance, member } from './api';
import type { BalanceCommand, Member } from './api';

const chips = (value: number) => value.toLocaleString('ko-KR');
/** 네트워크 결과가 불명확하면 작성 폼을 잠그고 같은 명령·요청 ID로만 재시도한다. */
export function BalanceEditor({ user, onSaved }: { user: Member; onSaved: (user: Member) => void }) {
  const [amount, setAmount] = useState(String(user.chip_balance));
  const [reason, setReason] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<BalanceCommand>();
  const [message, setMessage] = useState('');
  const [saved, setSaved] = useState(false);
  const run = async (command: BalanceCommand) => {
    if (pending) return;
    setPending(true); setMessage(''); setSaved(false);
    try {
      const result = await changeBalance(user.id, command);
      setUncertain(undefined); setConfirmed(false); setReason(''); setSaved(true);
      setMessage(`수정 완료: ${chips(result.balanceBefore)} → ${chips(result.balanceAfter)}칩 · 요청 ${result.requestId}`);
      // 저장 응답의 과거 잔액 대신 서버 최신 값을 가져온다. 갱신 실패가 저장 실패로 오인되지 않게 분리한다.
      try { const fresh = await member(user.id); onSaved(fresh); setAmount(String(fresh.chip_balance)); }
      catch { setMessage((previous) => previous + ' · 최신 잔액 조회에 실패했습니다. 회원을 다시 선택해 주세요.'); }
    } catch (error) {
      if (error instanceof ApiError) {
        setUncertain(undefined); setConfirmed(false);
        setMessage(error.message + (error.code === 'STALE_BALANCE' ? ' 회원을 다시 조회해 주세요.' : ''));
      } else {
        setUncertain(command); setMessage('처리 결과를 아직 확인하지 못했어요. 같은 요청 확인·재시도로 결과를 확인해 주세요.');
      }
    } finally { setPending(false); }
  };
  return <form className="admin-adjust" onSubmit={(event) => {
    event.preventDefault();
    if (pending || uncertain) return;
    const problem = balanceError(amount,reason);
    if (problem) { setMessage(problem); setSaved(false); return; }
    if (!confirmed) { setMessage('대상과 변경 금액 확인에 체크해 주세요.'); return; }
    void run({ requestId: crypto.randomUUID(), expectedBalance: user.chip_balance, balance: Number(amount), reason: reason.trim() });
  }}>
    <h3>회원 잔액 수정</h3>
    <p><strong>@{user.login_id}</strong> · 현재 {chips(user.chip_balance)}칩</p>
    <label className="field">변경 후 잔액<input inputMode="numeric" value={amount} disabled={pending || Boolean(uncertain)} onChange={(e) => { setAmount(e.target.value); setConfirmed(false); }} /></label>
    <label className="field">변경 사유<textarea value={reason} maxLength={300} disabled={pending || Boolean(uncertain)} onChange={(e) => { setReason(e.target.value); setConfirmed(false); }} placeholder="예: 게임 오류 보상 지급" /></label>
    {!balanceError(amount,reason) && <p>변경: {chips(user.chip_balance)} → {chips(Number(amount))}칩 (차이 {chips(Number(amount)-user.chip_balance)}칩)</p>}
    <label className="admin-confirm"><input type="checkbox" checked={confirmed} disabled={pending || Boolean(uncertain)} onChange={(e) => setConfirmed(e.target.checked)} />대상 회원·변경 후 잔액·사유를 확인했습니다.</label>
    <button className="primary" disabled={pending || Boolean(uncertain) || user.status !== 'ACTIVE'}>잔액 수정 확정</button>
    {uncertain && <button className="primary" type="button" disabled={pending} onClick={() => void run(uncertain)}>같은 요청 확인·재시도</button>}
    {message && <p role={saved ? 'status' : 'alert'} className="message">{message}</p>}
    <p className="admin-note">진행 중인 게임이나 포커 착석 상태에서는 수정할 수 없어요. 증감 내역·관리자·변경 사유가 기록돼요.</p>
  </form>;
}
