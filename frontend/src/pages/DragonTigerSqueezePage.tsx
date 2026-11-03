import { ROUTE_HREF } from '../app/routes';
import { DragonTigerSqueezeTable } from '../features/squeeze/DragonTigerSqueezeTable';

export function DragonTigerSqueezePage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <DragonTigerSqueezeTable />
  </>;
}
