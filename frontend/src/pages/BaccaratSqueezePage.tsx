import { ROUTE_HREF } from '../app/routes';
import { BaccaratSqueezeTable } from '../features/squeeze/BaccaratSqueezeTable';

export function BaccaratSqueezePage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <BaccaratSqueezeTable />
  </>;
}
