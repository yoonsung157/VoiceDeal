import { useRef, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { appVersion, recentClientErrors } from '../../shared/errorLog';
import { reportError, resolveReport, sendReport } from './api';
import type { ReportCommand, ResolveCommand } from './api';
import { MAX_IMAGES, imageProblem, shrinkImage } from './images';
import type { ReportImage } from './images';

/**
 * 화면 아래 "오류 신고" 버튼과 신고 창. 회원이 쓴 설명과 함께 지금 화면 경로·브라우저·화면 파일 이름·최근 화면 오류를 보낸다.
 * 사진(화면 캡처 등)은 3장까지 붙일 수 있고, 보내기 전에 브라우저에서 줄인다.
 * 결과가 불명확하면 같은 요청 ID로만 다시 보낸다.
 */
export function ReportButton() {
  const dialog = useRef<HTMLDialogElement>(null);
  const [text, setText] = useState('');
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<ReportCommand>();
  const [message, setMessage] = useState('');
  const [sent, setSent] = useState(false);
  const [errors, setErrors] = useState<string[]>([]);
  const [images, setImages] = useState<ReportImage[]>([]);
  const [shrinking, setShrinking] = useState(false);
  const fileInput = useRef<HTMLInputElement>(null);
  const addFiles = async (files: FileList | null) => {
    if (!files?.length) return;
    setShrinking(true); setMessage(''); setSent(false);
    let next = images;
    try {
      for (const file of Array.from(files)) {
        const problem = imageProblem(next.length, file);
        if (problem) { setMessage(problem); break; }
        try { next = [...next, await shrinkImage(file)]; }
        catch (error) { setMessage(error instanceof Error && error.message.includes('사진') ? error.message : '이 사진을 읽지 못했어요. 다른 사진을 골라 주세요.'); }
      }
      setImages(next);
    } finally { setShrinking(false); if (fileInput.current) fileInput.current.value = ''; }
  };
  const open = () => { setErrors(recentClientErrors()); setMessage(''); setSent(false); dialog.current?.showModal(); };
  const close = () => dialog.current?.close();
  const run = async (command: ReportCommand) => {
    if (pending) return;
    setPending(true); setMessage('');
    try {
      const result = await sendReport(command);
      setUncertain(undefined); setText(''); setImages([]); setSent(true);
      setMessage(`신고 #${result.reportId}을 받았어요. 고마워요! 확인해서 고칠게요.`);
    } catch (error) {
      if (error instanceof ApiError) { setUncertain(undefined); setMessage(error.message); }
      else { setUncertain(command); setMessage('보냈는지 아직 확인하지 못했어요. 같은 신고 다시 보내기를 눌러 주세요.'); }
    } finally { setPending(false); }
  };
  const locked = pending || shrinking || Boolean(uncertain);
  return <>
    <button type="button" className="report-open" onClick={open} aria-haspopup="dialog">오류 신고</button>
    <dialog ref={dialog} className="help-dialog" aria-labelledby="report-title" onClick={(event) => { if (event.target === event.currentTarget) close(); }}>
      <form className="help-body report-form" onSubmit={(event) => {
        event.preventDefault();
        if (locked) return;
        const problem = reportError(text);
        if (problem) { setMessage(problem); setSent(false); return; }
        void run({ requestId: crypto.randomUUID(), message: text.trim(), route: location.hash || '#/', userAgent: navigator.userAgent,
          appVersion: appVersion(), clientErrors: errors, images: images.map(({ mimeType, data }) => ({ mimeType, data })) });
      }}>
        <div className="help-head">
          <div><p className="eyebrow">REPORT A BUG</p><h2 id="report-title">오류 신고</h2></div>
          <button type="button" className="help-x" onClick={close} aria-label="오류 신고 닫기">×</button>
        </div>
        <label className="field">무엇이 잘못됐나요?<textarea value={text} maxLength={1000} disabled={locked} rows={5}
          placeholder="예: 블랙잭에서 스탠드를 눌렀는데 화면이 멈췄어요" onChange={(e) => { setText(e.target.value); setSent(false); }} /></label>
        <div className="report-images">
          <span className="label">사진 (선택, {MAX_IMAGES}장까지)</span>
          <div className="report-thumbs">
            {images.map((image, i) => <figure key={i} className="report-thumb">
              <img src={image.data} alt={`붙인 사진 ${i + 1}`} />
              <button type="button" className="help-x" disabled={locked} aria-label={`사진 ${i + 1} 빼기`}
                onClick={() => setImages((list) => list.filter((_, j) => j !== i))}>×</button>
            </figure>)}
            {images.length < MAX_IMAGES && <label className={`report-add${locked ? ' disabled' : ''}`}>
              {shrinking ? '줄이는 중…' : '+ 사진 붙이기'}
              <input ref={fileInput} type="file" accept="image/*" multiple disabled={locked} onChange={(e) => void addFiles(e.target.files)} />
            </label>}
          </div>
        </div>
        <p className="admin-note">함께 보내는 것: 지금 화면({location.hash || '#/'}), 브라우저 정보, 최근 화면 오류 {errors.length}줄{images.length ? `, 사진 ${images.length}장` : ''}. 비밀번호 같은 정보는 보내지 않아요.</p>
        {errors.length > 0 && <details className="report-errors"><summary>최근 화면 오류 보기</summary><ol>{errors.map((line, i) => <li key={i}>{line}</li>)}</ol></details>}
        <button className="primary" disabled={locked}>{pending ? '보내는 중' : '신고 보내기'}</button>
        {uncertain && <button className="primary" type="button" disabled={pending} onClick={() => void run(uncertain)}>같은 신고 다시 보내기</button>}
        {message && <p role={sent ? 'status' : 'alert'} className={sent ? 'notice' : 'message'}>{message}</p>}
      </form>
    </dialog>
  </>;
}

/** 관리자 오류 신고함의 처리 완료·되돌리기 버튼. */
export function ResolveButton({ id, resolved, onSaved }: { id: number; resolved: boolean; onSaved: () => void }) {
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<ResolveCommand>();
  const [message, setMessage] = useState('');
  const run = async (command: ResolveCommand) => {
    if (pending) return;
    setPending(true); setMessage('');
    try { await resolveReport(id, command); setUncertain(undefined); onSaved(); }
    catch (error) {
      if (error instanceof ApiError) { setUncertain(undefined); setMessage(error.message); }
      else { setUncertain(command); setMessage('처리 결과를 아직 확인하지 못했어요. 같은 요청 확인·재시도를 눌러 주세요.'); }
    } finally { setPending(false); }
  };
  return <div className="inquiry-ignore">
    {uncertain
      ? <button type="button" className="primary" disabled={pending} onClick={() => void run(uncertain)}>같은 요청 확인·재시도</button>
      : <button type="button" className={resolved ? 'cancel' : 'primary'} disabled={pending}
        onClick={() => void run({ requestId: crypto.randomUUID(), resolved: !resolved })}>{resolved ? '처리 전으로 되돌리기' : '처리 완료'}</button>}
    {message && <p role="alert" className="message">{message}</p>}
  </div>;
}
