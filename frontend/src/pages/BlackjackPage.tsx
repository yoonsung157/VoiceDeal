import { ROUTE_HREF } from '../app/routes';
import { BlackjackTable } from '../features/blackjack/BlackjackTable';

export function BlackjackPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <BlackjackTable />
  </>;
}
