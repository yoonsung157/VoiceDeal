import { useEffect, useRef, useState } from 'react';
import { ROUTE_HREF } from '../../app/routes';
import { playSound } from '../../shared/sound/engine';
import { browserStorage, type Storage } from '../../shared/storage';

/** 가입한 회원 id를 적어 두는 곳. 가입하다 새로고침해도 튜토리얼이 남고, 한 번 닫으면 지운다. */
export const TUTORIAL_PENDING_KEY = 'voicedeal.tutorial.pending';

export function markTutorialPending(userId: number, storage: Storage = browserStorage) {
  storage.set(TUTORIAL_PENDING_KEY, String(userId));
}

export function isTutorialPending(userId: number, storage: Storage = browserStorage) {
  return storage.get(TUTORIAL_PENDING_KEY) === String(userId);
}

export function clearTutorialPending(storage: Storage = browserStorage) {
  storage.remove(TUTORIAL_PENDING_KEY);
}

type Slide = { title: string; lines: string[] };

export const SLIDES: Slide[] = [
  { title: '환영해요!', lines: [
    '가입 선물로 10,000칩을 드렸어요.',
    '실제 돈이 아닌 가상 칩이에요. 돈으로 사거나 바꿀 수 없고, 게임을 즐기는 데만 써요.',
  ] },
  { title: '게임 고르기', lines: [
    '로비에서 카드 게임·머신·테이블 게임·멀티플레이 중 하나를 골라요.',
    '규칙이 궁금하면 게임 화면의 “? 도움말”을 눌러 보세요.',
  ] },
  { title: '말로 베팅하기', lines: [
    '마이크 버튼을 누른 채로 “뱅커에 오백”처럼 말하고 손을 떼요.',
    '알아들은 내용이 화면에 표시되고, 버튼으로도 똑같이 할 수 있어요.',
    '아이폰은 사파리에서만 음성 인식이 돼요.',
  ] },
  { title: '칩이 모자라면', lines: [
    '위쪽 칩 옆 “+ 충전”으로 10,000칩을 무료로 받아요.',
    '잔액이 100칩 미만일 때, 하루 4번까지 받을 수 있어요. 결과를 기다리는 판이 있으면 끝난 뒤에 받아요.',
  ] },
  { title: '위쪽 메뉴', lines: [
    '🔊 소리·배경음 설정, ✉ 메시지함(칩 선물도 여기서 받아요), 상점(카드 뒷면·딜러 꾸미기), 친구.',
    '내 닉네임을 누르면 마이페이지예요. 이 안내도 거기서 다시 볼 수 있어요.',
  ] },
  { title: '이제 시작해요', lines: [
    '처음이라면 규칙이 쉬운 바카라부터 추천해요.',
  ] },
];

/** 가입 직후 한 번, 또는 마이페이지에서 다시 보는 여섯 장짜리 안내. 도움말 창과 같은 브라우저 기본 dialog를 쓴다. */
export function Tutorial({ open, onClose }: { open: boolean; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [index, setIndex] = useState(0);
  useEffect(() => {
    const el = dialog.current;
    if (!el) return;
    if (open && !el.open) {
      setIndex(0);
      if (typeof el.showModal === 'function') el.showModal(); else el.setAttribute('open', '');
    } else if (!open && el.open) {
      if (typeof el.close === 'function') el.close(); else el.removeAttribute('open');
    }
  }, [open]);
  const go = (next: number) => { playSound('page'); setIndex(next); };
  const slide = SLIDES[index];
  const last = index === SLIDES.length - 1;
  return <dialog ref={dialog} className="help-dialog tutorial-dialog" aria-labelledby="tutorial-title"
    // Esc로 닫혀도(브라우저 기본 cancel) 본 것으로 친다.
    onCancel={(event) => { event.preventDefault(); onClose(); }}>
    <div className="help-body">
      <div className="help-head">
        <div>
          <p className="eyebrow">WELCOME · {index + 1}/{SLIDES.length}</p>
          <h2 id="tutorial-title">{slide.title}</h2>
        </div>
        <button type="button" className="help-x" onClick={onClose} aria-label="안내 닫기">×</button>
      </div>
      {slide.lines.map((line) => <p key={line}>{line}</p>)}
      <div className="tutorial-dots" aria-hidden="true">
        {SLIDES.map((s, i) => <span key={s.title} className={i === index ? 'on' : undefined} />)}
      </div>
      <div className="tutorial-nav">
        {index > 0 ? <button type="button" onClick={() => go(index - 1)}>이전</button> : <button type="button" onClick={onClose}>건너뛰기</button>}
        {last
          ? <span className="tutorial-end">
              <button type="button" onClick={onClose}>로비 둘러보기</button>
              <a className="button primary" href={ROUTE_HREF.baccarat} onClick={onClose}>바카라부터 해 보기</a>
            </span>
          : <button type="button" className="primary" onClick={() => go(index + 1)}>다음</button>}
      </div>
    </div>
  </dialog>;
}

/** 마이페이지의 "튜토리얼 다시 보기". */
export function TutorialReplay() {
  const [open, setOpen] = useState(false);
  return <>
    <button type="button" onClick={() => { playSound('page'); setOpen(true); }}>튜토리얼 다시 보기</button>
    <Tutorial open={open} onClose={() => setOpen(false)} />
  </>;
}
