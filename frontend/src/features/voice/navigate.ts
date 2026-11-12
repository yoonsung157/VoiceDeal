import { ROUTE_HREF } from '../../app/routes';
import { getBalance } from '../../shared/api/client';
import type { NavCommand } from './navCommand';

export interface NavOutcome { message: string; applied: boolean }
interface Options { isAdmin: boolean; signedIn: boolean; go?: (href: string) => void; balance?: () => Promise<number> }

const defaultGo = (href: string) => { if (window.location.hash !== href) window.location.hash = href; };
const defaultBalance = () => getBalance(AbortSignal.timeout(8000)).then((body) => body.balance);

/**
 * 화면 이동·잔액 명령을 실행하고 화면에 보일 문구를 돌려준다. 잔액은 소리로 읽지 않고 글자로만 보인다
 * (계속 듣기가 켜져 있으면 읽어 준 말을 다시 알아들어 같은 명령이 되풀이될 수 있어서).
 */
export async function performNav(command: NavCommand, { isAdmin, signedIn, go = defaultGo, balance = defaultBalance }: Options): Promise<NavOutcome> {
  if (command.kind === 'balance') {
    if (!signedIn) return { message: '로그인하면 잔액을 알려 드릴게요.', applied: false };
    try {
      const chips = await balance();
      return { message: `지금 잔액은 ${chips.toLocaleString('ko-KR')}칩이에요.`, applied: true };
    } catch {
      return { message: '잔액을 불러오지 못했어요. 잠시 뒤 다시 물어봐 주세요.', applied: false };
    }
  }
  if (command.route === 'admin' && !isAdmin) return { message: '관리자 화면은 관리자만 열 수 있어요.', applied: false };
  go(ROUTE_HREF[command.route]);
  return { message: `${command.label}${toward(command.label)} 갈게요.`, applied: true };
}

/** "로/으로": 마지막 글자에 받침이 있고 그 받침이 ㄹ이 아니면 "으로". 괄호로 끝나면 괄호 앞 글자를 본다. */
export function toward(word: string): string {
  const last = word.replace(/\s*\([^)]*\)\s*$/, '').trim().slice(-1);
  const code = last.charCodeAt(0) - 0xac00;
  if (code < 0 || code > 11171) return '(으)로';
  const final = code % 28;
  return final === 0 || final === 8 ? '로' : '으로';
}
