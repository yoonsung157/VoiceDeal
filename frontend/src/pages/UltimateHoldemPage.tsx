import { ROUTE_HREF } from '../app/routes';
import { UltimateHoldemTable } from '../features/ultimateHoldem/UltimateHoldemTable';

export function UltimateHoldemPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <UltimateHoldemTable />
  </>;
}
