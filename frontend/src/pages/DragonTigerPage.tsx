import { ROUTE_HREF } from '../app/routes';
import { DragonTigerTable } from '../features/dragonTiger/DragonTigerTable';

export function DragonTigerPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <DragonTigerTable />
  </>;
}
