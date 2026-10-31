import { useEffect, useState } from 'react';
import { checkHealth } from '../shared/api/health';
import { BaccaratPage } from '../pages/BaccaratPage';
import { BlackjackPage } from '../pages/BlackjackPage';
import { HomePage } from '../pages/HomePage';
import { VoiceLabPage } from '../pages/VoiceLabPage';
import { ROUTE_HREF, useRoute } from './routes';

export function App() {
  const route = useRoute();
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
  return <main>
    <header className="topbar">
      <a className="brand" href={ROUTE_HREF.home}>VOICEDEAL</a>
      <p role="status" className="status"><span className={`dot${status === '서버 연결됨' ? ' ok' : ''}`} aria-hidden="true" />{status}</p>
    </header>
    {route === 'baccarat' ? <BaccaratPage /> : route === 'blackjack' ? <BlackjackPage />
      : route === 'voice-lab' ? <VoiceLabPage /> : <HomePage />}
  </main>;
}
