import { useState } from "react";
import { patch, post, type Location, type Station } from "../api";
import { isAdmin } from "../App";
import { Badge, Empty, ErrorBanner, Field, Row, Screen, Switch, toast, useAction, useLoad } from "../ui";

export default function Stations() {
  const { data, error, reload } = useLoad<Station[]>("/admin/stations");
  const [name, setName] = useState("");
  const [branch, setBranch] = useState("");
  const action = useAction();
  const add = () => action.run(async () => { await post("/admin/stations", { name, branch }); setName(""); setBranch(""); toast("Station added"); await reload(); });
  const toggle = (s: Station, active: boolean) => action.run(async () => { await patch(`/admin/stations/${s.id}`, { ...s, active }); await reload(); });
  return (
    <Screen title="Outside stations" back="/setup">
      <ErrorBanner error={error ?? action.error} />
      {data?.length === 0 && <Empty>No stations yet.</Empty>}
      {data?.map((s) => (
        <Row key={s.id} icon="station" title={s.name} sub={[s.branch, s.bc_vendor_no && `BC vendor ${s.bc_vendor_no}`].filter(Boolean).join(" · ") || "–"}
          right={isAdmin() ? <Switch on={s.active} label={`${s.name} active`} onChange={(v) => toggle(s, v)} /> : undefined} />
      ))}
      {isAdmin() && (
        <div className="card" style={{ display: "flex", flexDirection: "column", gap: 10 }}>
          <b>Add a station</b>
          <Field label="Name"><input value={name} onChange={(e) => setName(e.target.value)} placeholder="Ceypetco" /></Field>
          <Field label="Branch / town"><input value={branch} onChange={(e) => setBranch(e.target.value)} placeholder="Kandy Rd" /></Field>
          <button className="btn primary" disabled={name.trim().length < 2 || action.busy} onClick={add}>Add station</button>
        </div>
      )}
    </Screen>
  );
}

export function Locations() {
  const { data, error, reload } = useLoad<Location[]>("/admin/locations");
  const [code, setCode] = useState("");
  const [name, setName] = useState("");
  const [q, setQ] = useState("");
  const action = useAction();
  const add = () => action.run(async () => { await post("/admin/locations", { code, name }); setCode(""); setName(""); toast("Location added"); await reload(); });
  const update = (l: Location, change: Partial<Location>) => action.run(async () => { await patch(`/admin/locations/${l.code}`, change); await reload(); });
  const list = (data ?? []).filter((l) => !q || `${l.code} ${l.name}`.toUpperCase().includes(q.toUpperCase()));
  return (
    <Screen title="Locations and sites" back="/setup">
      <p className="note">Sites that receive fuel in barrels appear on the tablet under "Give fuel › Site". Switch off codes like IN-TRANSIT or INV_ADJ.</p>
      <Field label="Search"><input value={q} onChange={(e) => setQ(e.target.value)} /></Field>
      <ErrorBanner error={error ?? action.error} />
      {list.map((l) => (
        <Row key={l.code} icon="site" title={<>{l.code} {l.from_bc && <Badge kind="neutral">BC</Badge>}</>}
          sub={`${l.name}${l.active ? (l.receives_barrels ? " · gets barrels" : " · no barrels") : " · off"}`}
          right={isAdmin() ? <Switch on={l.active && l.receives_barrels} label={`${l.code} gets barrels`} onChange={(v) => update(l, v ? { active: true, receives_barrels: true } : { receives_barrels: false })} /> : undefined} />
      ))}
      {isAdmin() && (
        <div className="card" style={{ display: "flex", flexDirection: "column", gap: 10 }}>
          <b>Add a location by hand</b>
          <p className="note">Only if it is not in Business Central yet. Use the same code as BC.</p>
          <div className="inline">
            <Field label="Code"><input value={code} onChange={(e) => setCode(e.target.value.toUpperCase())} /></Field>
            <Field label="Name"><input value={name} onChange={(e) => setName(e.target.value)} /></Field>
          </div>
          <button className="btn primary" disabled={code.length < 2 || !name || action.busy} onClick={add}>Add location</button>
        </div>
      )}
    </Screen>
  );
}
