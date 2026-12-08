import { useParams } from "react-router-dom";
import type { Asset, Movement } from "../api";
import { litres } from "../format";
import { Badge, Empty, ErrorBanner, Ownership, Screen, Stat, useLoad } from "../ui";
import { MovementRow } from "./rows";

interface History { asset: Asset; total_ml: number; from_stores_ml: number; outside_ml: number; movements: Movement[] }

export default function AssetHistory() {
  const { id } = useParams();
  const { data, error } = useLoad<History>(`/admin/assets/${id}/history`);
  const weekAgo = Date.now() - 7 * 86_400_000;
  const week = data?.movements.filter((m) => m.occurred_at >= weekAgo) ?? [];
  const weekMl = week.reduce((s, m) => s + m.asset_delta_ml, 0);
  const fills = week.filter((m) => m.kind !== "adjustment").length;
  const withReadings = data?.movements.filter((m) => m.reading).length ?? 0;

  return (
    <Screen title={data?.asset.plate ?? "Vehicle"} back>
      <ErrorBanner error={error} />
      {data && (
        <>
          <div className="stats">
            <Stat label="This week" value={litres(weekMl)} />
            <Stat label="Fills" value={fills} />
          </div>
          <div style={{ display: "flex", gap: 6, alignItems: "center", flexWrap: "wrap" }}>
            <Badge kind="neutral">{data.asset.asset_type || data.asset.kind}</Badge>
            <Ownership value={data.asset.ownership} />
            {data.asset.rental_supplier && <span className="note">{data.asset.rental_supplier}</span>}
            {!data.asset.active && <Badge kind="high">Inactive</Badge>}
            <span className="note">{data.asset.code}{data.asset.tank_ml ? ` · tank ${litres(data.asset.tank_ml)}` : ""}</span>
          </div>
          <p className="note">Shown: {litres(data.from_stores_ml)} from stores, {litres(data.outside_ml)} at outside stations (last 500 entries).</p>
          {data.movements.length === 0 && <Empty>No fuel recorded for this {data.asset.kind} yet.</Empty>}
          {data.movements.map((m) => <MovementRow key={m.id} m={m} />)}
          <p className="note">Efficiency: {withReadings >= 3 ? "readings available, see the Excel export" : "insufficient data (no readings)"}</p>
        </>
      )}
    </Screen>
  );
}
