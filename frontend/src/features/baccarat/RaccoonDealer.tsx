/** 너구리 딜러 그림. 카드를 공개하는 동안(dealing) 살짝 움직인다. */
export function RaccoonDealer({ dealing }: { dealing: boolean }) {
  return <div className={`dealer${dealing ? ' dealing' : ''}`}>
    <svg viewBox="0 0 200 180" role="img" aria-label="너구리 딜러">
      <ellipse cx="100" cy="80" rx="78" ry="70" className="dealer-halo" />
      {/* 정장과 나비넥타이 */}
      <path d="M26 180 Q34 128 100 122 Q166 128 174 180 Z" className="dealer-suit" />
      <path d="M84 125 L100 162 L116 125 Z" className="dealer-shirt" />
      <path d="M70 128 L100 172 M130 128 L100 172" className="dealer-lapel" />
      <path d="M100 136 L82 127 L82 145 Z M100 136 L118 127 L118 145 Z" className="dealer-tie" />
      <circle cx="100" cy="136" r="4" className="dealer-tie" />
      {/* 귀 */}
      <ellipse cx="54" cy="40" rx="20" ry="22" className="dealer-fur" />
      <ellipse cx="146" cy="40" rx="20" ry="22" className="dealer-fur" />
      <ellipse cx="55" cy="43" rx="10" ry="12" className="dealer-dark" />
      <ellipse cx="145" cy="43" rx="10" ry="12" className="dealer-dark" />
      {/* 얼굴, 이마 줄무늬, 눈가 검은 마스크 */}
      <ellipse cx="100" cy="80" rx="60" ry="50" className="dealer-fur" />
      <path d="M46 90 Q58 62 100 66 Q142 62 154 90 Q142 122 100 126 Q58 122 46 90 Z" className="dealer-light" />
      <path d="M100 32 L91 64 L109 64 Z" className="dealer-dark" />
      <path d="M42 80 Q58 60 92 74 Q100 80 108 74 Q142 60 158 80 Q152 98 128 98 Q110 94 100 88 Q90 94 72 98 Q48 98 42 80 Z" className="dealer-mask" />
      <circle cx="72" cy="83" r="7" className="dealer-eye" />
      <circle cx="128" cy="83" r="7" className="dealer-eye" />
      <circle cx="73" cy="84" r="4" className="dealer-pupil" />
      <circle cx="127" cy="84" r="4" className="dealer-pupil" />
      <circle cx="74.5" cy="82" r="1.4" className="dealer-eye" />
      <circle cx="128.5" cy="82" r="1.4" className="dealer-eye" />
      <ellipse cx="100" cy="103" rx="8" ry="5.5" className="dealer-dark" />
      <path d="M100 108 Q94 116 87 111 M100 108 Q106 116 113 111" className="dealer-mouth" />
    </svg>
    <p className="dealer-name">DEALER</p>
  </div>;
}
