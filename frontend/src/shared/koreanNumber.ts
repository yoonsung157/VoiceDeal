const DIGITS: Record<string, number> = { 일: 1, 이: 2, 삼: 3, 사: 4, 오: 5, 육: 6, 칠: 7, 팔: 8, 구: 9 };
const UNITS: Record<string, number> = { 십: 10, 백: 100, 천: 1000 };

/**
 * '천오백', '3천', '1만', '2500' 같은 표기를 숫자로 바꾼다.
 * '오백천'처럼 단위가 커지거나 '오삼'처럼 숫자가 이어지면 말을 고친 것일 수 있어 NaN을 돌려준다.
 */
export function parseKoreanNumber(token: string): number {
  let total = 0;
  let section = 0;
  let num: number | null = null;
  let lastUnit = Infinity;
  for (const part of token.match(/\d+|./g) ?? []) {
    const digit = /^\d+$/.test(part) ? Number(part) : DIGITS[part];
    if (digit !== undefined) {
      if (num !== null || digit >= lastUnit) return NaN;
      num = digit;
    } else if (part in UNITS) {
      if (UNITS[part] >= lastUnit) return NaN;
      section += (num ?? 1) * UNITS[part]; num = null; lastUnit = UNITS[part];
    } else if (part === '만') {
      if (total) return NaN;
      total = (section + (num ?? 0) || 1) * 10_000; section = 0; num = null; lastUnit = Infinity;
    }
  }
  return total + section + (num ?? 0);
}

/**
 * 단위(십·백·천·만)나 아라비아 숫자가 있는 덩어리만 금액으로 본다. '오'처럼 한 글자만 있으면 다른 말일 수 있다.
 * 숫자 뒤의 '천'은 '촌'으로 받아 적히곤 해서('삼천' → '삼촌', 2026-11-04 실제 마이크 시험) 천으로 읽는다.
 * 단위 바로 뒤의 '이요·이에요·이예요·입니다'는 말끝이라 '이'를 숫자 2로 읽지 않는다('오백이요' → 오백, 2026-11-11 점검 ⑯).
 * '이천'처럼 단위 앞의 '이'는 그대로 숫자다.
 */
export const amountTokens = (text: string) =>
  (text.replace(/([\d일이삼사오육칠팔구])촌/g, '$1천')
    .replace(/([십백천만])\s*(?:이(?=\s*(?:요|에요|예요))|입니다)/g, '$1')
    .match(/[\d일이삼사오육칠팔구십백천만]+/g) ?? [])
    .filter((token) => /[\d십백천만]/.test(token));
