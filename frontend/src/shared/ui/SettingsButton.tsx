import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { sound as appSound } from '../sound/engine';
import type { SoundEngine } from '../sound/engine';
import { voiceSettings as appVoice } from '../../features/voice/alwaysOn';
import type { VoiceSettings } from '../../features/voice/alwaysOn';
import { recognitionConstructor } from '../../features/voice/inputs';
import { REVEAL_SPEEDS, revealSettings as appReveal, useRevealSpeed } from '../revealSpeed';
import type { RevealSettings } from '../revealSpeed';

/**
 * 상단 바의 ⚙ 설정 버튼. 누르면 소리(켜기/끄기·볼륨·효과음·알림음·배경음), 음성(계속 켜두기), 연출(카드 공개 속도),
 * 안내(튜토리얼 다시 보기) 칸이 열린다.
 * 소리를 꺼 두면 버튼 귀퉁이에 🔇를 붙인다. onTutorial이 없으면(로그인 전) 안내 칸을 숨긴다.
 * 첫 누름·키 입력 때 브라우저 소리 장치를 켜도록 앱이 뜰 때 한 번 연결한다.
 */
export function SettingsButton({ engine = appSound, onTutorial, voice = appVoice, voiceSupported = Boolean(recognitionConstructor()), reveal = appReveal }: {
  engine?: SoundEngine; onTutorial?: () => void; voice?: VoiceSettings; voiceSupported?: boolean; reveal?: RevealSettings;
}) {
  const [settings, setSettings] = useState(engine.current);
  const alwaysOn = useSyncExternalStore((cb) => voice.subscribe(cb), () => voice.alwaysOn);
  const speed = useRevealSpeed(reveal);
  const [open, setOpen] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => engine.subscribe(setSettings), [engine]);
  useEffect(() => engine.attach(), [engine]);
  useEffect(() => {
    if (!open) return;
    const outside = (event: PointerEvent) => { if (!box.current?.contains(event.target as Node)) setOpen(false); };
    const escape = (event: KeyboardEvent) => { if (event.key === 'Escape') setOpen(false); };
    document.addEventListener('pointerdown', outside);
    document.addEventListener('keydown', escape);
    return () => { document.removeEventListener('pointerdown', outside); document.removeEventListener('keydown', escape); };
  }, [open]);

  const audible = settings.on && settings.volume > 0;
  const percent = Math.round(settings.volume * 100);
  return <div className="sound" ref={box}>
    <button type="button" className="sound-button" aria-expanded={open} aria-haspopup="dialog"
      aria-label={audible ? `설정 (소리 켜짐, ${percent}%)` : '설정 (소리 꺼짐)'} onClick={() => setOpen((v) => !v)}>
      <span aria-hidden="true">⚙</span>
      {!audible && <span className="settings-muted" aria-hidden="true">🔇</span>}
    </button>
    {open && <div className="sound-panel" role="dialog" aria-label="설정">
      <h3 className="settings-title">소리</h3>
      <label className="sound-row"><input type="checkbox" checked={settings.on} onChange={(e) => engine.update({ on: e.target.checked })} /> 소리</label>
      <label className="sound-row">볼륨
        <input type="range" min={0} max={100} step={5} value={percent} disabled={!settings.on} aria-valuetext={`${percent}%`}
          onChange={(e) => engine.update({ volume: Number(e.target.value) / 100 })} />
        <span className="sound-percent">{percent}%</span></label>
      <label className="sound-row"><input type="checkbox" checked={settings.effects} disabled={!settings.on}
        onChange={(e) => engine.update({ effects: e.target.checked })} /> 효과음</label>
      <label className="sound-row"><input type="checkbox" checked={settings.alerts} disabled={!settings.on}
        onChange={(e) => engine.update({ alerts: e.target.checked })} /> 알림음(내 차례 등)</label>
      <label className="sound-row"><input type="checkbox" checked={settings.music} disabled={!settings.on}
        onChange={(e) => engine.update({ music: e.target.checked })} /> 배경음</label>
      <p className="sound-note">음성 인식이 듣는 동안은 효과음이 나지 않아요.</p>
      <h3 className="settings-title">음성</h3>
      <label className="sound-row"><input type="checkbox" checked={alwaysOn && voiceSupported} disabled={!voiceSupported}
        onChange={(e) => voice.setAlwaysOn(e.target.checked)} /> 음성 계속 켜두기</label>
      <p className="sound-note">{voiceSupported
        ? '누르지 않아도 계속 들어요. 게임 화면에서는 게임 명령을, 어느 화면에서나 “블랙잭 가자”·“로비”·“내 잔액 얼마야”를 알아들어요. 다른 탭으로 가면 쉬었다가 돌아오면 다시 들어요.'
        : '이 브라우저는 음성 인식을 지원하지 않아요(아이폰은 Safari, 그 밖에는 Chrome).'}</p>
      <h3 className="settings-title">연출</h3>
      <fieldset className="settings-choice" aria-label="카드 연출 속도">
        {REVEAL_SPEEDS.map(({ value, label }) => <label key={value} className="settings-option">
          <input type="radio" name="reveal-speed" value={value} checked={speed === value} onChange={() => reveal.setSpeed(value)} />{label}
        </label>)}
      </fieldset>
      <p className="sound-note">블랙잭·얼티밋 홀덤·비디오 포커·스퀴즈에서 카드를 여는 간격과 결과까지 기다리는 시간이에요. 빠르게는 절반, 즉시는 기다리지 않아요.</p>
      {onTutorial && <>
        <h3 className="settings-title">안내</h3>
        <button type="button" className="settings-action" onClick={() => { setOpen(false); onTutorial(); }}>튜토리얼 다시 보기</button>
      </>}
    </div>}
  </div>;
}
