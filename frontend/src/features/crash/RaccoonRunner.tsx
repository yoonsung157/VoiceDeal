/**
 * 크래시의 너구리(옆모습 몸통 + 너구리 찾기와 같은 얼굴). pose에 따라 다리를 천천히(걷기)·빠르게(뛰기) 흔들고,
 * 로켓이면 다리를 접고 로켓에 올라탄다. 넘어짐·폭발은 CSS(.crash-runner.crashed)가 그린다.
 */
export type RunnerPose = 'ready' | 'walk' | 'run' | 'rocket';

export function RaccoonRunner({ pose }: { pose: RunnerPose }) {
  return <svg className="crash-raccoon" viewBox="0 0 130 96" aria-hidden="true">
    {pose === 'rocket' && <g className="crash-rocket">
      <path className="crash-flame" d="M14 70 Q-6 76 14 82 Q4 76 14 70Z" />
      <path d="M18 66 H96 Q118 72 96 86 H18Z" fill="#e2e8f0" stroke="#64748b" strokeWidth="1.5" />
      <path d="M96 66 Q118 72 96 86Z" fill="#f43f5e" />
      <circle cx="80" cy="76" r="4.5" fill="#00f2fe" stroke="#64748b" strokeWidth="1.2" />
      <path d="M18 66 L8 58 L28 66Z M18 86 L8 94 L28 86Z" fill="#f43f5e" />
    </g>}
    <g className="crash-tail">
      <path d="M34 50 Q14 40 6 54 Q16 62 34 58Z" fill="#c4956a" />
      <path d="M22 45 Q19 52 22 60 M14 47 Q11 53 14 59" stroke="#7a5234" strokeWidth="4" fill="none" strokeLinecap="round" />
    </g>
    {pose !== 'rocket' && <g className="crash-legs">
      <rect className="leg leg-a" x="38" y="56" width="7" height="20" rx="3.5" fill="#7a5234" />
      <rect className="leg leg-b" x="47" y="56" width="7" height="20" rx="3.5" fill="#8b6a4a" />
      <rect className="leg leg-b" x="66" y="56" width="7" height="20" rx="3.5" fill="#7a5234" />
      <rect className="leg leg-a" x="75" y="56" width="7" height="20" rx="3.5" fill="#8b6a4a" />
    </g>}
    <ellipse className="crash-body" cx="60" cy="52" rx="28" ry={pose === 'rocket' ? 13 : 16} fill="#c4956a" />
    <ellipse cx="62" cy="58" rx="18" ry="7" fill="#f5ead9" opacity=".8" />
    <g className="crash-head" transform="translate(76 8) scale(.78)">
      <path d="M15 25 19 9 29 19Z M49 25 45 9 35 19Z" fill="#c4956a" />
      <path d="M18 21 20 13 25 19Z M46 21 44 13 39 19Z" fill="#7a5234" />
      <ellipse cx="32" cy="35" rx="19" ry="15" fill="#c4956a" />
      <path d="M17 37Q32 56 47 37Q32 44 17 37Z" fill="#f5ead9" />
      <ellipse cx="32" cy="25" rx="3" ry="6" fill="#f5ead9" />
      <path d="M14 33Q22 24 30 32Q32 34 34 32Q42 24 50 33Q42 41 34 37Q32 36 30 37Q22 41 14 33Z" fill="#2b1d14" />
      <circle cx="24" cy="33" r="2.8" fill="#fff" /><circle cx="40" cy="33" r="2.8" fill="#fff" />
      <circle className="crash-eye" cx="25.2" cy="33.4" r="1.3" fill="#2b1d14" /><circle className="crash-eye" cx="41.2" cy="33.4" r="1.3" fill="#2b1d14" />
      <ellipse cx="32" cy="42" rx="2.8" ry="1.9" fill="#2b1d14" />
    </g>
    {pose === 'rocket' && <path d="M62 44 L80 30" stroke="#7a5234" strokeWidth="6" strokeLinecap="round" />}
  </svg>;
}
