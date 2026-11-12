import { useState } from 'react';
import type { FormEvent } from 'react';
import { ApiError } from '../../shared/api/client';
import { changeNickname, changePassword, logOut, withdraw } from './api';
import type { Me } from './api';
import { nicknameError, passwordError } from './validation';

interface Props { me: Me; onChange: (me: Me) => void; onSignedOut: () => void }
type Feedback = { kind: 'ok' | 'error'; text: string } | undefined;

export function AccountPanel({ me, onChange, onSignedOut }: Props) {
  const [pending, setPending] = useState(false);
  const [feedback, setFeedback] = useState<Record<string, Feedback>>({});
  const [nickname, setNickname] = useState(me.nickname);
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [withdrawPassword, setWithdrawPassword] = useState('');
  const [confirmWithdraw, setConfirmWithdraw] = useState(false);

  // Runs one account action; a 401 means the session is gone (expired or ended elsewhere).
  const run = async (key: string, problem: string | undefined, action: () => Promise<string | void>) => {
    if (problem) { setFeedback({ [key]: { kind: 'error', text: problem } }); return; }
    setPending(true); setFeedback({});
    try {
      const done = await action();
      if (done) setFeedback({ [key]: { kind: 'ok', text: done } });
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) { onSignedOut(); return; }
      setFeedback({ [key]: { kind: 'error', text: error instanceof ApiError ? error.message : '서버에 연결할 수 없어요.' } });
    } finally {
      setPending(false);
    }
  };
  const onSubmit = (handler: () => Promise<void>) => (event: FormEvent) => { event.preventDefault(); void handler(); };
  const message = (key: string) => {
    const item = feedback[key];
    return item && <p className={item.kind === 'ok' ? 'form-ok' : 'form-error'} role={item.kind === 'ok' ? 'status' : 'alert'}>{item.text}</p>;
  };

  return <section className="account-panel" aria-labelledby="account-title">
    <div className="account-heading">
      <div>
        <p className="eyebrow">MY ACCOUNT</p>
        <h1 id="account-title">{me.nickname}님</h1>
        <p className="account-meta">@{me.loginId}</p>
      </div>
      <button type="button" className="cancel" disabled={pending} onClick={() => void run('logout', undefined, async () => { await logOut(); onSignedOut(); })}>로그아웃</button>
    </div>
    {message('logout')}

    <details>
      <summary>닉네임 변경</summary>
      <form className="auth-form" noValidate onSubmit={onSubmit(() => run('nickname', nicknameError(nickname), async () => {
        const updated = await changeNickname(nickname);
        onChange(updated); setNickname(updated.nickname);
        return '닉네임을 바꿨어요.';
      }))}>
        <label className="field">새 닉네임<input value={nickname} maxLength={30} onChange={(event) => setNickname(event.target.value)} /></label>
        {message('nickname')}
        <button type="submit" className="primary" disabled={pending}>저장</button>
      </form>
    </details>

    <details>
      <summary>비밀번호 변경</summary>
      <form className="auth-form" noValidate onSubmit={onSubmit(() => run('password',
        !currentPassword ? '현재 비밀번호를 입력해 주세요.' : passwordError(newPassword), async () => {
          await changePassword(currentPassword, newPassword);
          setCurrentPassword(''); setNewPassword('');
          return '비밀번호를 바꿨어요. 다른 기기에서는 로그아웃됐어요.';
        }))}>
        <label className="field">현재 비밀번호
          <input type="password" autoComplete="current-password" value={currentPassword} onChange={(event) => setCurrentPassword(event.target.value)} />
        </label>
        <label className="field">새 비밀번호 (8자 이상)
          <input type="password" autoComplete="new-password" value={newPassword} onChange={(event) => setNewPassword(event.target.value)} />
        </label>
        {message('password')}
        <button type="submit" className="primary" disabled={pending}>변경</button>
      </form>
    </details>

    <details>
      <summary>회원 탈퇴</summary>
      <form className="auth-form" noValidate onSubmit={onSubmit(() => run('withdraw',
        !withdrawPassword ? '비밀번호를 입력해 주세요.' : !confirmWithdraw ? '안내를 확인하고 체크해 주세요.' : undefined, async () => {
          await withdraw(withdrawPassword);
          onSignedOut();
        }))}>
        <p className="notice">탈퇴하면 이 아이디로 다시 로그인하거나 가입할 수 없어요. 보유 칩은 사라지고 거래 기록은 보관돼요.</p>
        <label className="field">비밀번호
          <input type="password" autoComplete="current-password" value={withdrawPassword} onChange={(event) => setWithdrawPassword(event.target.value)} />
        </label>
        <label className="consent"><input type="checkbox" checked={confirmWithdraw} onChange={(event) => setConfirmWithdraw(event.target.checked)} />위 내용을 확인했어요.</label>
        {message('withdraw')}
        <button type="submit" className="danger" disabled={pending}>탈퇴하기</button>
      </form>
    </details>
  </section>;
}
