/**
 * 닉네임에 그 회원이 상점에서 착용한 테두리와 글자색을 입힌다(옛 서버 응답처럼 값이 없거나 기본이면 그대로).
 * 테두리는 바깥 칸, 글자색은 안쪽 글자에 따로 두어 무지개 테두리와 무지개 글자가 함께 쓰여도 서로 덮지 않는다.
 */
export function NameTag({ name, frame, color }: { name: string; frame?: string | null; color?: string | null }) {
  return <span className="name-tag" data-name-frame={frame && frame !== 'FRAME_NONE' ? frame : undefined}>
    <span className="name-text" data-name-color={color && color !== 'COLOR_NONE' ? color : undefined}>{name}</span>
  </span>;
}
