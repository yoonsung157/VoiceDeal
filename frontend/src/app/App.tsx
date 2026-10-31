import { useEffect, useState } from 'react';
import { checkHealth } from '../shared/api/health';
import { VoicePanel } from '../features/voice/VoicePanel';
import { BaccaratTable } from '../features/baccarat/BaccaratTable';

export function App() {
  const [status, setStatus] = useState('서버 연결 확인 중');
  useEffect(() => {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 5000);
    let active = true;
    checkHealth(controller.signal)
      .then((ok) => { if (active) setStatus(ok ? '서버 연결됨' : '서버 상태 확인 필요'); })
      .catch(() => { if (active) setStatus('서버에 연결할 수 없습니다'); })
      .finally(() => clearTimeout(timeout));
    return () => { active = false; clearTimeout(timeout); controller.abort(); };
  }, []);
  return <main><p className="brand">VOICEDEAL</p><h1>목소리로 시작하는<br />나만의 카지노</h1>
    <p>가상 칩으로 즐기는 바카라. 블랙잭은 준비하고 있어요.</p>
    <p role="status" className="status">{status}</p>
    <BaccaratTable />
    <VoicePanel />
  </main>;
}
