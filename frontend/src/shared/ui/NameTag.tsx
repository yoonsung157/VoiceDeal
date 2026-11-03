/** 닉네임에 그 회원이 상점에서 착용한 테두리를 씌운다(옛 서버 응답처럼 값이 없거나 '테두리 없음'이면 글자만). */
export function NameTag({ name, frame }: { name: string; frame?: string | null }) {
  return <span className="name-tag" data-name-frame={frame && frame !== 'FRAME_NONE' ? frame : undefined}>{name}</span>;
}
