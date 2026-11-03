import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import './styles.css';
import { installErrorLog } from '../shared/errorLog';

// 오류 신고에 함께 보낼 최근 화면 오류를 모으기 시작한다.
installErrorLog();

// 화면 파일은 들어갈 때 받는데, 배포 뒤에는 옛 파일이 지워져 열어 둔 탭이 게임에 못 들어간다.
// 그때 새 버전으로 한 번 새로고침한다(1분 안에 또 실패하면 되풀이하지 않고 오류로 둔다).
window.addEventListener('vite:preloadError', (event) => {
  const key = 'voicedeal.reloadedAt';
  let last = 0;
  try { last = Number(sessionStorage.getItem(key)) || 0; } catch { /* 저장소를 못 쓰면 바로 새로고침 */ }
  if (Date.now() - last < 60_000) return;
  try { sessionStorage.setItem(key, String(Date.now())); } catch { /* 무시 */ }
  event.preventDefault();
  location.reload();
});

createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>);
