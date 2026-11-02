import { ROUTE_HREF } from '../app/routes';
import { RouletteTable } from '../features/roulette/RouletteTable';

export function RoulettePage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <RouletteTable />
  </>;
}
