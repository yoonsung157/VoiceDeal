import type { Route } from '../../app/routes';

/**
 * 어느 화면에서나 쓰는 음성 명령: 화면 이동("블랙잭 가자", "로비", "상점 열어")과 잔액 묻기("내 잔액 얼마야").
 * 2026-11-12 사용자 지시("A로 가자"). 게임 화면에서는 게임 명령을 먼저 해석하고, 그게 아닐 때만 이것을 본다(strict).
 */
export type NavCommand = { kind: 'go'; route: Route; label: string } | { kind: 'balance' };

/** 긴 이름을 먼저 본다(예: "바카라 스퀴즈"가 "바카라"보다 먼저, "얼티밋 홀덤"이 "홀덤"보다 먼저). */
const PLACES: { route: Route; label: string; words: string[]; page?: boolean }[] = [
  { route: 'baccarat-squeeze', label: '바카라 (스퀴즈)', words: ['바카라스퀴즈', '스퀴즈바카라'] },
  { route: 'dragon-tiger-squeeze', label: '드래곤 타이거 (스퀴즈)', words: ['드래곤타이거스퀴즈', '용호스퀴즈', '스퀴즈드래곤타이거'] },
  { route: 'ultimate-holdem', label: '얼티밋 홀덤', words: ['얼티밋홀덤', '얼티메이트홀덤', '얼티밋'] },
  { route: 'video-poker', label: '비디오 포커', words: ['비디오포커'] },
  { route: 'seven-poker', label: '세븐 포커', words: ['세븐포커', '7포커', '포커'] },
  { route: 'holdem', label: '텍사스 홀덤', words: ['텍사스홀덤', '홀덤'] },
  { route: 'hilo', label: '하이로우', words: ['하이로우', '하이로'] },
  { route: 'dragon-tiger', label: '드래곤 타이거', words: ['드래곤타이거', '용호'] },
  { route: 'baccarat', label: '바카라', words: ['바카라'] },
  { route: 'blackjack', label: '블랙잭', words: ['블랙잭', '블랙젝'] },
  { route: 'slot', label: '슬롯', words: ['슬롯머신', '슬롯'] },
  { route: 'roulette', label: '룰렛', words: ['룰렛'] },
  { route: 'sic-bo', label: '다이사이', words: ['다이사이', '식보'] },
  { route: 'raccoon-hunt', label: '너구리 찾기', words: ['너구리찾기'] },
  { route: 'raccoon-race', label: '너구리 경주', words: ['너구리경주', '경주', '레이스'] },
  { route: 'crash', label: '너구리 크래시', words: ['너구리크래시', '크래시', '크래쉬'] },
  { route: 'home', label: '로비', words: ['로비', '메인화면', '메인', '홈화면', '홈', '처음화면'], page: true },
  { route: 'shop', label: '상점', words: ['상점', '샵', '가게'], page: true },
  { route: 'my', label: '마이페이지', words: ['마이페이지', '내정보', '내페이지'], page: true },
  { route: 'friends', label: '친구', words: ['친구목록', '친구창', '친구'], page: true },
  { route: 'admin', label: '관리자', words: ['관리자페이지', '관리자화면', '관리자'], page: true },
];

/** 옮겨 달라는 말. 이것이 있으면 어디서든 이동으로 본다. */
const MOVE = /(가자|가줘|가 줘|가요|갈래|가$|로가|으로가|이동|열어|켜줘|켜 줘|보여줘|보여 줘|들어가|틀어|하자|할래|하러)/;
const NEGATION = /(말고|하지마|가지마|안가|안 가|취소)/;
const BALANCE = /(잔액|잔고|내칩|칩얼마|칩몇|칩이얼마|돈얼마|얼마남|얼마있|몇칩)/;

/**
 * 들은 문장을 화면 이동·잔액 명령으로 해석한다. 못 알아들으면 null.
 * strict(게임 화면): 게임 명령과 헷갈리지 않게, 옮겨 달라는 말이 있거나 문장 전체가 장소 이름일 때만 이동으로 본다.
 */
export function parseNavCommand(transcript: string, { strict = false }: { strict?: boolean } = {}): NavCommand | null {
  const said = transcript.replace(/[.,!?~·]/g, '').trim();
  const compact = said.replace(/\s+/g, '');
  if (!compact || NEGATION.test(said)) return null;
  if (BALANCE.test(compact)) return { kind: 'balance' };
  const moving = MOVE.test(said) || MOVE.test(compact);
  for (const place of PLACES) {
    const word = place.words.find((w) => compact.includes(w));
    if (!word) continue;
    const alone = compact === word || compact === word + '로' || compact === word + '으로';
    if (strict && !moving && !alone) return null;
    if (!strict && !moving && !alone && !place.page && compact.length > word.length + 4) return null;
    return { kind: 'go', route: place.route, label: place.label };
  }
  return null;
}

/** 도움말·안내에 보이는 예시. */
export const NAV_EXAMPLES = ['블랙잭 가자', '로비', '상점 열어', '내 잔액 얼마야'];
