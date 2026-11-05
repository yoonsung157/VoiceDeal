import { useRef, type ReactNode } from 'react';
import { playSound } from '../sound/engine';

/** 도움말 버튼과 팝업. 브라우저 기본 dialog를 써서 Esc 닫기·포커스 가두기를 따로 만들지 않는다. */
export function HelpDialog({ title, children }: { title: string; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const close = () => dialog.current?.close();
  return <>
    <button type="button" className="help-open" onClick={() => { playSound('page'); dialog.current?.showModal(); }} aria-haspopup="dialog">? 도움말</button>
    <dialog ref={dialog} className="help-dialog" aria-label={title}
      onClick={(event) => { if (event.target === event.currentTarget) close(); }}>
      <div className="help-body">
        {/* 열릴 때 첫 버튼에 포커스가 가므로 위쪽에 닫기를 두어 내용 맨 위부터 보이게 한다. */}
        <div className="help-head">
          <div>
            <p className="eyebrow">HOW TO PLAY</p>
            <h2>{title}</h2>
          </div>
          <button type="button" className="help-x" onClick={close} aria-label="도움말 닫기">×</button>
        </div>
        {children}
        <button type="button" className="primary help-close" onClick={close}>닫기</button>
      </div>
    </dialog>
  </>;
}
