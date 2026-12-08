import { Link } from "react-router-dom";
import type { Dashboard } from "../api";
import { ago, litres } from "../format";
import { Empty, ErrorBanner, Icon, Screen, Stat, useLoad } from "../ui";
import { MovementRow } from "./rows";

export default function Live() {
  const { data, error, loading } = useLoad<Dashboard>("/admin/dashboard", 30_000);
  const loadedAt = data ? Date.now() : null;
  const issued = data?.stores.reduce((sum, s) => sum + s.given_today_ml, 0) ?? 0;
  const review = data ? data.alerts_open.high + data.alerts_open.medium + data.counts_waiting + data.corrections_waiting : 0;

  return (
    <Screen title="Live" icon="fuel">
      <ErrorBanner error={error} />
      {loading && !data && <Empty>Loading…</Empty>}
      {data && (
        <>
          <div className="stats">
            <Stat label="Issued today" value={litres(issued)} />
            {data.stores.length === 1
              ? <Stat label={`${data.stores[0].code} stock`} value={litres(data.stores[0].stock_ml)} warn={(data.stores[0].stock_ml ?? 0) < 0} />
              : <Stat label="Outside fuel today" value={litres(data.outside_today_ml)} />}
          </div>
          {data.stores.length > 1 && data.stores.map((s) => (
            <div className="card" key={s.id}>
              <div style={{ display: "flex", justifyContent: "space-between", alignItems: "baseline" }}>
                <b>{s.code}</b><span style={{ fontSize: 22, fontWeight: 600 }}>{litres(s.stock_ml)}</span>
              </div>
              <div className="note">{s.name} · given today {litres(s.given_today_ml)} · tablet {ago(s.tablet_last_seen)}</div>
              {s.capacity_ml ? <div className="bar"><i style={{ width: `${Math.max(0, Math.min(100, ((s.stock_ml ?? 0) / s.capacity_ml) * 100))}%` }} /></div> : null}
            </div>
          ))}
          <p className="note">Updated {ago(loadedAt)}{data.stores.length === 1 ? ` · tablet seen ${ago(data.stores[0].tablet_last_seen)}` : ""}</p>
          {review > 0 && (
            <Link to="/alerts" className="banner warn"><Icon name="warn" size={20} />{review} item{review > 1 ? "s" : ""} need review. Tap to open</Link>
          )}
          {data.erp.enabled && data.erp.last_error && (
            <Link to="/erp" className="banner error"><Icon name="erp" size={20} />Business Central link: {data.erp.last_error}</Link>
          )}
          {data.recent.length === 0 && <Empty>No fuel recorded yet. Entries appear here as soon as a tablet syncs.</Empty>}
          {data.recent.map((m) => <MovementRow key={m.id} m={m} />)}
          {data.recent.length > 0 && <Link className="btn" to="/setup/reports">All entries and reports</Link>}
        </>
      )}
    </Screen>
  );
}
