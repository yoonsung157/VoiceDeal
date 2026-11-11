import { useState } from 'react';
import type { FormEvent } from 'react';
import { ApiError } from '../../shared/api/client';
import { logIn, signUp } from './api';
import type { Me } from './api';
import { markTutorialPending } from '../onboarding/Tutorial';
import { loginIdError, nicknameError, passwordError } from './validation';

type Mode = 'login' | 'signup';

export function AuthPanel({ onAuthenticated }: { onAuthenticated: (me: Me) => void }) {
  const [mode, setMode] = useState<Mode>('login');
  const [loginId, setLoginId] = useState('');
  const [password, setPassword] = useState('');
  const [nickname, setNickname] = useState('');
  const [error, setError] = useState('');
  const [pending, setPending] = useState(false);

  const switchMode = (next: Mode) => { setMode(next); setError(''); setPassword(''); };
  const submit = async (event: FormEvent) => {
    event.preventDefault();
    // Login only checks presence so that the response never hints which rule an existing account breaks.
    const problem = mode === 'signup'
      ? loginIdError(loginId) ?? passwordError(password) ?? nicknameError(nickname)
      : (!loginId.trim() || !password ? '아이디와 비밀번호를 입력해 주세요.' : undefined);
    if (problem) { setError(problem); return; }
    setPending(true); setError('');
    try {
      if (mode === 'signup') {
        const me = await signUp(loginId, password, nickname);
        // 가입 직후 첫 화면에서 튜토리얼을 한 번 띄운다(App이 읽음).
        markTutorialPending(me.id);
        onAuthenticated(me);
      } else {
        onAuthenticated(await logIn(loginId, password));
      }
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : '서버에 연결할 수 없어요.');
    } finally {
      setPending(false);
    }
  };

  return <section className="auth-panel" aria-labelledby="auth-title">
    <div className="tabs" role="tablist" aria-label="로그인 또는 회원가입">
      <button type="button" role="tab" aria-selected={mode === 'login'} onClick={() => switchMode('login')}>로그인</button>
      <button type="button" role="tab" aria-selected={mode === 'signup'} onClick={() => switchMode('signup')}>회원가입</button>
    </div>
    <h2 id="auth-title">{mode === 'login' ? '다시 오셨네요' : '가입하면 10,000칩을 드려요'}</h2>
    <form className="auth-form" onSubmit={(event) => void submit(event)} noValidate>
      <label className="field">아이디
        <input value={loginId} onChange={(event) => setLoginId(event.target.value)} autoComplete="username"
          autoCapitalize="none" spellCheck={false} maxLength={40} required />
      </label>
      {mode === 'signup' && <p className="hint">영문 소문자, 숫자, _ · 4~20자</p>}
      <label className="field">비밀번호
        <input type="password" value={password} onChange={(event) => setPassword(event.target.value)}
          autoComplete={mode === 'login' ? 'current-password' : 'new-password'} required />
      </label>
      {mode === 'signup' && <>
        <p className="hint">8자 이상</p>
        <label className="field">닉네임
          <input value={nickname} onChange={(event) => setNickname(event.target.value)} autoComplete="nickname" maxLength={30} required />
        </label>
      </>}
      {error && <p className="form-error" role="alert">{error}</p>}
      <button type="submit" className="primary" disabled={pending}>
        {pending ? '처리 중…' : mode === 'login' ? '로그인' : '가입하고 시작하기'}
      </button>
    </form>
  </section>;
}
