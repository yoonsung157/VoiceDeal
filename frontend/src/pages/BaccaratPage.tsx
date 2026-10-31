import { ROUTE_HREF } from '../app/routes';
import { BaccaratTable } from '../features/baccarat/BaccaratTable';

export function BaccaratPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <BaccaratTable />
  </>;
}
