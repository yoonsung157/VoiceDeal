import { ROUTE_HREF } from '../app/routes';
import { RaccoonHuntTable } from '../features/raccoonHunt/RaccoonHuntTable';

export function RaccoonHuntPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <RaccoonHuntTable />
  </>;
}
