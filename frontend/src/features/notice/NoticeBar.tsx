import { useEffect, useState } from 'react';
import { onServerBack } from '../../shared/api/serverBack';
import { browserStorage } from '../../shared/storage';
import type { Storage } from '../../shared/storage';
import { DISMISSED_NOTICE_KEY, NOTICE_REFRESH_MS, currentNotice } from './api';
import type { Notice } from './api';

interface Props { load?: (signal: AbortSignal) => Promise<Notice | null>; storage?: Storage; refreshMs?: number }

/**
 * 모든 화면 맨 위의 공지 띠(로그인 전에도 보임). 화면을 열 때, 몇 분마다, 서버가 멈췄다 돌아왔을 때 다시 읽는다.
 * 닫으면 그 공지 번호를 브라우저에 적어 같은 공지는 다시 안 띄운다. 공지를 못 읽으면 아무것도 보이지 않는다.
 */
export function NoticeBar({ load = currentNotice, storage = browserStorage, refreshMs = NOTICE_REFRESH_MS }: Props) {
  const [notice, setNotice] = useState<Notice | null>(null);
  const [dismissed, setDismissed] = useState(() => storage.get(DISMISSED_NOTICE_KEY));
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    load(controller.signal).then(setNotice, () => { /* 공지는 덤이다. 실패하면 지금 띠를 그대로 둔다. */ });
    const timer = setTimeout(() => setAttempt((n) => n + 1), refreshMs);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [load, refreshMs, attempt]);
  useEffect(() => onServerBack(() => setAttempt((n) => n + 1)), []);
  if (!notice || dismissed === String(notice.id)) return null;
  const close = () => { storage.set(DISMISSED_NOTICE_KEY, String(notice.id)); setDismissed(String(notice.id)); };
  return <div className="notice-bar" role="status" aria-label="공지">
    <span className="notice-tag" aria-hidden="true">공지</span>
    <p className="notice-text">{notice.body}</p>
    <button type="button" className="notice-close" aria-label="공지 닫기" onClick={close}>×</button>
  </div>;
}
