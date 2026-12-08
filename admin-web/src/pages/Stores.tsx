import { useEffect, useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import { get, patch, post, type Location, type StoreWithDevices } from "../api";
import { ago, isoDay, litres, when } from "../format";
import { isAdmin } from "../App";
import { Badge, Empty, ErrorBanner, Field, KV, Row, Screen, Switch, toast, useAction, useLoad } from "../ui";

export default function Stores() {
  const { data, error } = useLoad<StoreWithDevices[]>("/admin/stores");
  const nav = useNavigate();
  return (
    <Screen title="Stores and tablets" back="/setup">
      <ErrorBanner error={error} />
      {data && data.length === 0 && <Empty>Add the first store. A store is a tank or barrel point that a storekeeper gives fuel from.</Empty>}
      {data?.map((s) => (
        <Row key={s.id} icon="store" to={`/setup/stores/${s.id}`} title={`${s.code} · ${litres(s.stock_ml)}`}
          sub={`${s.name} · ${s.devices.filter((d) => d.active).length} tablet(s) · ${s.active ? "active" : "closed"}`}
          right={(s.stock_ml ?? 0) < 0 ? <Badge kind="high">Below zero</Badge> : undefined} />
      ))}
      {isAdmin() && <div className="actions"><button className="btn primary" onClick={() => nav("/setup/stores/new")}>Add store</button></div>}
    </Screen>
  );
}

export function StoreForm() {
  const nav = useNavigate();
  const [locations, setLocations] = useState<Location[]>([]);
  const [f, setF] = useState({ code: "", name: "", location_code: "", bc_location_code: "", capacity_litres: "", opening_litres: "", opening_date: isoDay() });
  const action = useAction();
  useEffect(() => { get<Location[]>("/admin/locations").then(setLocations).catch(() => undefined); }, []);
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const save = () => action.run(async () => {
    const s = await post<{ id: string }>("/admin/stores", {
      code: f.code, name: f.name, location_code: f.location_code, bc_location_code: f.bc_location_code || null,
      capacity_litres: f.capacity_litres ? Number(f.capacity_litres) : null, opening_litres: Number(f.opening_litres || 0), opening_date: f.opening_date || null,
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
  const setStore = (active: boolean) => action.run(async () => { await patch(`/admin/stores/${s.id}`, { active }); await reload(); });
  return (
    <Screen title={s.code} back>
      <KV rows={[["Name", s.name], ["Location", `${s.location_code} · ${s.location_name}`], ["BC location", s.bc_location_code], ["Fuel", s.fuel],
        ["Recorded stock", litres(s.stock_ml)], ["Capacity", s.capacity_ml ? litres(s.capacity_ml) : null]]} />
      <ErrorBanner error={action.error} />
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
      {admin && <div className="actions"><button className="btn danger" onClick={() => setStore(!s.active)}>{s.active ? "Close this store" : "Open this store again"}</button></div>}
    </Screen>
  );
}
