import { useState } from 'react';

/** 로그인 전 임시 방식. 저장된 개발용 사용자가 없을 때 게임 화면 대신 보여 준다. */
export function DevUserGate({ onCreate, message }: { onCreate: (nickname: string) => void; message: string }) {
  const [nickname, setNickname] = useState('');
  return <form className="dev-user" onSubmit={(event) => { event.preventDefault(); onCreate(nickname); }}>
    <p className="eyebrow">DEV ONLY</p>
    <h3>개발용 사용자 만들기</h3>
    <p className="muted">로그인 전 임시 방식이에요. 새 사용자는 10,000칩으로 시작해요.</p>
    <label className="field">닉네임<input value={nickname} maxLength={30} onChange={(event) => setNickname(event.target.value)} placeholder="윤성" /></label>
    <button type="submit" className="primary">사용자 만들기</button>
    {message && <p role="alert" className="message">{message}</p>}
  </form>;
}
