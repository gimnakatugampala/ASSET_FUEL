import { useEffect, useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import { download, get, patch, post, type Location, type MeterReading, type Store, type StoreWithDevices } from "../api";
import { ago, isoDay, litres, when } from "../format";
import { isAdmin } from "../App";
import { Badge, Empty, ErrorBanner, Field, KV, Row, Screen, Switch, toast, useAction, useLoad } from "../ui";

export default function Stores() {
  const { data, error } = useLoad<StoreWithDevices[]>("/admin/stores");
  const nav = useNavigate();
  const action = useAction();
  const active = data?.filter((s) => s.active) ?? [];
  // Tanks of one location share its tablets, so they are listed together.
  const tabletsAt = (location: string) => (data ?? []).filter((x) => x.location_code === location).flatMap((x) => x.devices).filter((d) => d.active).length;
  return (
    <Screen title="Stores, tanks and tablets" back="/setup">
      <ErrorBanner error={error ?? action.error} />
      {data && data.length === 0 && <Empty>Add the first store. A store is a tank or barrel point that a storekeeper gives fuel from.</Empty>}
      {data?.map((s) => (
        <Row key={s.id} icon="store" to={`/setup/stores/${s.id}`} title={`${s.code} · ${litres(s.stock_ml)}`}
          sub={`${s.name} · ${s.location_code} · ${litres(s.issued_today_ml ?? 0)} given today · ${tabletsAt(s.location_code)} tablet(s)${s.has_meter ? " · pump meter" : ""}${s.active ? "" : " · closed"}`}
          right={(s.stock_ml ?? 0) < 0 ? <Badge kind="high">Below zero</Badge> : undefined} />
      ))}
      <p className="note">A tablet gives fuel from every tank at its location. Stick a tank QR label on each tank or pump so the storekeeper scans which one the fuel came from.</p>
      <div className="actions">
        {active.length > 0 && <button className="btn" disabled={action.busy} onClick={() => action.run(() => tankLabels(active))}>Print tank QR labels</button>}
        {isAdmin() && <button className="btn primary" onClick={() => nav("/setup/stores/new")}>Add store</button>}
      </div>
    </Screen>
  );
}

function tankLabels(stores: Store[]) {
  const name = stores.length === 1 ? stores[0].code : "tanks";
  return download("POST", "/admin/stores/labels.pdf", `tank-labels-${name}.pdf`, { store_ids: stores.map((s) => s.id) });
}

export function StoreForm() {
  const nav = useNavigate();
  const [locations, setLocations] = useState<Location[]>([]);
  const [f, setF] = useState({ code: "", name: "", location_code: "", bc_location_code: "", capacity_litres: "", opening_litres: "", opening_date: isoDay(), has_meter: false });
  const action = useAction();
  useEffect(() => { get<Location[]>("/admin/locations").then(setLocations).catch(() => undefined); }, []);
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const save = () => action.run(async () => {
    const s = await post<{ id: string }>("/admin/stores", {
      code: f.code, name: f.name, location_code: f.location_code, bc_location_code: f.bc_location_code || null,
      capacity_litres: f.capacity_litres ? Number(f.capacity_litres) : null, opening_litres: Number(f.opening_litres || 0), opening_date: f.opening_date || null,
      has_meter: f.has_meter,
    });
    toast("Store saved. Now create a tablet setup code.");
    nav(`/setup/stores/${s.id}`, { replace: true });
  });
  return (
    <Screen title="Add store" back>
      <Field label="Location (site)" hint={locations.length ? "" : "Add a location first in Setup › Locations"}>
        <select value={f.location_code} onChange={(e) => setF({ ...f, location_code: e.target.value, code: f.code || e.target.value, bc_location_code: f.bc_location_code || e.target.value })}>
          <option value="">Choose…</option>
          {locations.filter((l) => l.active).map((l) => <option key={l.code} value={l.code}>{l.code} · {l.name}</option>)}
        </select>
      </Field>
      <Field label="Store code" hint="Short, printed on every slip, e.g. KDW1"><input value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} /></Field>
      <Field label="Name"><input value={f.name} onChange={set("name")} placeholder="Kadawatha main tank" /></Field>
      <Field label="Business Central location code" hint="Where the office posts this store's GINs (e.g. KDW-FUEL1)"><input value={f.bc_location_code} onChange={(e) => setF({ ...f, bc_location_code: e.target.value.toUpperCase() })} /></Field>
      <div className="inline">
        <Field label="Tank capacity (L)"><input inputMode="decimal" value={f.capacity_litres} onChange={set("capacity_litres")} /></Field>
        <Field label="Opening stock (L)"><input inputMode="decimal" value={f.opening_litres} onChange={set("opening_litres")} /></Field>
      </div>
      <Field label="Opening stock is as at the start of" hint="Use the day the paper ledger balance was taken"><input type="date" value={f.opening_date} onChange={set("opening_date")} /></Field>
      <Row title="The pump has a litre meter" sub="The storekeeper reads it at the start and end of each day; the app compares it with the slips."
        right={<Switch on={f.has_meter} label="Pump meter" onChange={(v) => setF({ ...f, has_meter: v })} />} />
      <ErrorBanner error={action.error} />
      <div className="actions"><button className="btn primary" disabled={!f.code || !f.name || !f.location_code || action.busy} onClick={save}>Save store</button></div>
    </Screen>
  );
}

export function StoreDetail() {
  const { id } = useParams();
  const { data, error, reload } = useLoad<StoreWithDevices[]>("/admin/stores");
  const [code, setCode] = useState<{ code: string; expires_at: number } | null>(null);
  const action = useAction();
  const s = data?.find((x) => x.id === id);
  if (!s) return <Screen title="Store" back><ErrorBanner error={error} /></Screen>;
  const admin = isAdmin();
  const makeCode = () => action.run(async () => setCode(await post(`/admin/stores/${s.id}/enroll-code`)));
  const setDevice = (deviceId: string, active: boolean) => action.run(async () => { await patch(`/admin/devices/${deviceId}`, { active }); await reload(); });
  const [blockers, setBlockers] = useState<string[] | null>(null);
  const setStore = (active: boolean) => action.run(async () => {
    if (!active) {
      // Show everything that must be cleared first, instead of one error at a time.
      const check = await get<{ blockers: string[] }>(`/admin/stores/${s.id}/close-check`);
      setBlockers(check.blockers);
      if (check.blockers.length) return;
    }
    await patch(`/admin/stores/${s.id}`, { active });
    await reload();
  });
  const setMeter = (has_meter: boolean) => action.run(async () => { await patch(`/admin/stores/${s.id}`, { has_meter }); await reload(); });
  const setBarrels = (barrel_mode: string) => action.run(async () => { await patch(`/admin/stores/${s.id}`, { barrel_mode }); await reload(); });
  return (
    <Screen title={s.code} back>
      <KV rows={[["Name", s.name], ["Location", `${s.location_code} · ${s.location_name}`], ["BC location", s.bc_location_code], ["Fuel", s.fuel],
        ["Recorded stock", litres(s.stock_ml)], ["Given today", litres(s.issued_today_ml ?? 0)],
        ["Capacity", s.capacity_ml ? litres(s.capacity_ml) : null]]} />
      <ErrorBanner error={action.error} />
      <div className="actions"><button className="btn" disabled={action.busy} onClick={() => action.run(() => tankLabels([s]))}>Print tank QR label</button></div>
      <p className="section">Pump meter</p>
      <Row title="The pump has a litre meter" sub="Start and end of day readings are compared with the slips from this tank."
        right={admin ? <Switch on={!!s.has_meter} label="Pump meter" onChange={setMeter} /> : (s.has_meter ? "Yes" : "No")} />
      {s.has_meter && <MeterReadings storeId={s.id} />}
      <p className="section">Barrels</p>
      <Field label="How this store handles barrels" hint="QR tracked: each reusable barrel gets its own label and the storekeeper scans it to say where it is">
        <select value={s.barrel_mode ?? "litres"} disabled={!admin} onChange={(e) => setBarrels(e.target.value)}>
          <option value="disposable">Disposable: single use, counted in litres only</option>
          <option value="litres">Reusable, litres only: no barrel labels</option>
          <option value="tracked">Reusable, QR tracked: each barrel has a label and status</option>
        </select>
      </Field>
      {s.barrel_mode === "tracked" && <Row icon="qr" to={`/setup/barrels?store=${s.id}`} title="Barrels of this store" sub="Register, print labels, review losses" />}
      <p className="section">Tablets</p>
      {s.devices.length === 0 && <p className="note">No tablet yet.</p>}
      {s.devices.map((d) => (
        <Row key={d.id} icon="tablet" title={`Tablet ${d.letter} · ${d.name}`} sub={`Last sync ${ago(d.last_seen_at)}${d.active ? "" : " · switched off"}`}
          right={admin ? <Switch on={d.active} label="Tablet active" onChange={(v) => setDevice(d.id, v)} /> : undefined} />
      ))}
      {admin && !code && <button className="btn primary" disabled={action.busy || !s.active} onClick={makeCode}>Set up a tablet</button>}
      {code && (
        <div className="card">
          <b>Type this on the new tablet</b>
          <div className="big">{code.code.slice(0, 4)} {code.code.slice(4)}</div>
          <p className="note">Works once, until {when(code.expires_at)}. A lost or stolen tablet: switch it off above, and it stops syncing at once.</p>
        </div>
      )}
      {blockers && blockers.length > 0 && (
        <div className="banner warn"><b>This store cannot be closed yet</b><ul>{blockers.map((b) => <li key={b}>{b}</li>)}</ul></div>
      )}
      {admin && <div className="actions"><button className="btn danger" onClick={() => setStore(!s.active)}>{s.active ? "Close this store" : "Open this store again"}</button></div>}
    </Screen>
  );
}

/** Pump meter readings of one tank: litres the pump moved between readings against litres on the slips. */
function MeterReadings({ storeId }: { storeId: string }) {
  const { data, error } = useLoad<{ readings: MeterReading[]; tolerance_ml: number }>(`/admin/stores/${storeId}/meters?days=30`);
  if (error) return <ErrorBanner error={error} />;
  if (!data) return null;
  if (data.readings.length === 0) return <p className="note">No readings in the last 30 days.</p>;
  return (
    <table className="readsaved meters">
      <thead><tr><th>Read at</th><th>Meter</th><th>Pumped</th><th>On slips</th><th>Gap</th></tr></thead>
      <tbody>
        {data.readings.map((r) => {
          const gap = r.pumped_ml !== undefined && r.issued_ml !== undefined ? r.pumped_ml - r.issued_ml : null;
          const bad = gap !== null && (Math.abs(gap) > data.tolerance_ml || (r.pumped_ml ?? 0) < 0);
          return (
            <tr key={r.id} className={bad ? "changed" : undefined}>
              <td>{when(r.occurred_at)}{r.recorded_by_name ? ` · ${r.recorded_by_name}` : ""}{r.note ? ` · ${r.note}` : ""}</td>
              <td>{litres(r.reading_ml)}</td>
              <td>{r.pumped_ml === undefined ? "" : litres(r.pumped_ml)}</td>
              <td>{r.issued_ml === undefined ? "" : litres(r.issued_ml)}</td>
              <td>{gap === null ? "" : `${gap > 0 ? "+" : ""}${litres(gap)}`}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
