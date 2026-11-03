import { ROUTE_HREF } from '../app/routes';
import { RaccoonRaceTable } from '../features/raccoonRace/RaccoonRaceTable';

export function RaccoonRacePage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <RaccoonRaceTable />
  </>;
}
