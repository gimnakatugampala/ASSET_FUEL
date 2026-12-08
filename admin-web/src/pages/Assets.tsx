import { useEffect, useState } from "react";
import { useNavigate, useParams, useSearchParams } from "react-router-dom";
import { download, get, patch, post, type Asset, type Location } from "../api";
import { litres, when } from "../format";
import { isAdmin } from "../App";
import { Badge, Empty, ErrorBanner, Field, Ownership, Row, Screen, Segments, Switch, toast, useAction, useLoad } from "../ui";

type Filter = "all" | "company" | "rented" | "inactive";

export default function Assets() {
  const [params, setParams] = useSearchParams();
  const kind = (params.get("kind") ?? "vehicle") as "vehicle" | "machine";
  const [filter, setFilter] = useState<Filter>("all");
  const [q, setQ] = useState("");
  const { data, error, setData } = useLoad<Asset[]>(`/admin/assets?kind=${kind}`);
  const action = useAction();
  const admin = isAdmin();
  const nav = useNavigate();

  const list = (data ?? []).filter((a) =>
    (filter === "all" ? a.active : filter === "inactive" ? !a.active : a.active && a.ownership === filter) &&
    (!q || a.plate.includes(q.toUpperCase()) || a.code.includes(q.toUpperCase())));
  const all = data ?? [];
  const toggle = (a: Asset, active: boolean) => action.run(async () => {
    const saved = await patch<Asset>(`/admin/assets/${a.id}`, { active });
    setData(all.map((x) => (x.id === a.id ? { ...x, ...saved } : x)));
    toast(active ? `${a.plate} can receive fuel` : `${a.plate} switched off. Tablets will refuse it after their next sync.`);
  });

  return (
    <Screen title="Setup" back="/setup">
      <Segments value={kind} onChange={(k) => setParams({ kind: k })} options={[["vehicle", "Vehicles"], ["machine", "Machines"]]} />
      <p className="note">{all.length} {kind === "vehicle" ? "vehicles" : "machines"} · {all.filter((a) => a.ownership === "company").length} company · {all.filter((a) => a.ownership === "rented").length} rented</p>
      <Segments value={filter} onChange={setFilter} options={[["all", "All"], ["company", "Company"], ["rented", "Rented"], ["inactive", "Inactive"]]} />
      <Field label="Search plate or code"><input value={q} onChange={(e) => setQ(e.target.value)} inputMode="search" /></Field>
      <ErrorBanner error={error ?? action.error} />
      {data && list.length === 0 && <Empty>Nothing here.</Empty>}
      {list.map((a) => (
        <Row key={a.id} icon={kind === "vehicle" ? "truck" : "machine"} to={`/assets/${a.id}`}
          title={<>{a.plate} <Ownership value={a.ownership} /></>}
          sub={a.active
            ? `${a.asset_type}${a.rental_supplier ? ` · ${a.rental_supplier}` : ""} · ${a.label_printed_at ? "QR label printed" : "No label yet"} · ${litres(a.last_30_days_ml ?? 0)} in 30 days`
            : "Inactive. Cannot receive fuel."}
          right={admin ? <Switch on={a.active} label={`${a.plate} active`} onChange={(v) => toggle(a, v)} /> : undefined} />
      ))}
      {admin && (
        <div className="actions">
          <button className="btn primary" onClick={() => nav(`/setup/assets/new?kind=${kind}`)}>Add {kind}</button>
          <button className="btn" onClick={() => nav(`/setup/labels?kind=${kind}`)}>Select QR labels</button>
        </div>
      )}
    </Screen>
  );
}

export function AssetForm() {
  const { id } = useParams();
  const [params] = useSearchParams();
  const nav = useNavigate();
  const editing = !!id;
  const [kind, setKind] = useState<"vehicle" | "machine">((params.get("kind") as "vehicle" | "machine") ?? "vehicle");
  const [plate, setPlate] = useState("");
  const [type, setType] = useState("");
  const [ownership, setOwnership] = useState<"company" | "rented">("company");
  const [supplier, setSupplier] = useState("");
  const [tank, setTank] = useState("");
  const [home, setHome] = useState("");
  const [locations, setLocations] = useState<Location[]>([]);
  const action = useAction();

  useEffect(() => { get<Location[]>("/admin/locations").then(setLocations).catch(() => undefined); }, []);
  useEffect(() => {
    if (!id) return;
    get<{ asset: Asset }>(`/admin/assets/${id}/history`).then(({ asset: a }) => {
      setKind(a.kind); setPlate(a.plate); setType(a.asset_type); setOwnership(a.ownership); setSupplier(a.rental_supplier);
      setTank(a.tank_ml ? String(a.tank_ml / 1000) : ""); setHome(a.home_location_code ?? "");
    });
  }, [id]);

  const save = () => action.run(async () => {
    const body = { plate, asset_type: type, ownership, rental_supplier: supplier, tank_litres: tank ? Number(tank) : null, home_location_code: home || null };
    const a = editing ? await patch<Asset>(`/admin/assets/${id}`, body) : await post<Asset>("/admin/assets", { ...body, kind });
    toast(editing ? "Saved" : `${a.plate} saved as ${a.code}. Print its label next.`);
    if (editing) nav(-1); else nav(`/setup/labels?kind=${a.kind}&select=${a.id}`);
  });

  return (
    <Screen title={editing ? "Edit" : kind === "vehicle" ? "Add vehicle" : "Add machine"} back>
      {!editing && (
        <Field label="Asset category">
          <div className="choice">
            <button type="button" className={kind === "vehicle" ? "on" : ""} onClick={() => setKind("vehicle")}>Vehicle</button>
            <button type="button" className={kind === "machine" ? "on" : ""} onClick={() => setKind("machine")}>Machine</button>
          </div>
        </Field>
      )}
      <Field label={kind === "vehicle" ? "Registration number" : "Machine ID"} hint="Shown on the tablet and the printed slip. The QR code never changes, even if this does.">
        <input value={plate} onChange={(e) => setPlate(e.target.value.toUpperCase())} placeholder={kind === "vehicle" ? "LN-3374" : "PC200-08"} />
      </Field>
      <Field label={kind === "vehicle" ? "Vehicle type" : "Machine type"}>
        <input value={type} onChange={(e) => setType(e.target.value)} placeholder={kind === "vehicle" ? "Tipper, lorry, cab…" : "Excavator, loader, generator…"} list="types" />
        <datalist id="types">{(kind === "vehicle" ? ["Tipper", "Lorry", "Double cab", "Bowser", "Van"] : ["Excavator", "Loader", "Roller", "Grader", "Generator", "Concrete mixer"]).map((t) => <option key={t} value={t} />)}</datalist>
      </Field>
      <Field label="Ownership">
        <div className="choice">
          <button type="button" className={ownership === "company" ? "on" : ""} onClick={() => setOwnership("company")}>Company</button>
          <button type="button" className={ownership === "rented" ? "on" : ""} onClick={() => setOwnership("rented")}>Rented</button>
        </div>
      </Field>
      {ownership === "rented" && <Field label="Rental supplier"><input value={supplier} onChange={(e) => setSupplier(e.target.value)} /></Field>}
      <div className="inline">
        <Field label="Tank size (litres)" hint="Used for the 'more than the tank' alert"><input inputMode="decimal" value={tank} onChange={(e) => setTank(e.target.value.replace(/[^\d.]/g, ""))} /></Field>
        <Field label="Home site">
          <select value={home} onChange={(e) => setHome(e.target.value)}>
            <option value="">–</option>
            {locations.map((l) => <option key={l.code} value={l.code}>{l.code}</option>)}
          </select>
        </Field>
      </div>
      <ErrorBanner error={action.error} />
      <div className="spacer" />
      <div className="actions"><button className="btn primary" disabled={plate.trim().length < 2 || action.busy} onClick={save}>{editing ? "Save" : "Save asset"}</button></div>
    </Screen>
  );
}

export function Labels() {
  const [params] = useSearchParams();
  const [kind, setKind] = useState<"vehicle" | "machine">((params.get("kind") as "vehicle" | "machine") ?? "vehicle");
  const { data, error, reload } = useLoad<Asset[]>(`/admin/assets?active=true`);
  const [selected, setSelected] = useState<Set<string>>(() => new Set(params.get("select") ? [params.get("select")!] : []));
  const action = useAction();
  const list = (data ?? []).filter((a) => a.kind === kind);
  const unprinted = (data ?? []).filter((a) => !a.label_printed_at).length;
  const flip = (id: string) => setSelected((s) => { const n = new Set(s); if (n.has(id)) n.delete(id); else n.add(id); return n; });
  const print = (unprintedOnly: boolean) => action.run(async () => {
    await download("POST", "/admin/assets/labels.pdf", `asset-fuel-labels.pdf`, unprintedOnly ? { unprinted_only: true } : { asset_ids: [...selected] });
    toast("Label sheet downloaded. Print at 100% scale on weatherproof sticker paper.");
    setSelected(new Set());
    reload();
  });
  return (
    <Screen title="Print QR labels" back>
      <Segments value={kind} onChange={setKind} options={[["vehicle", "Vehicles"], ["machine", "Machines"]]} />
      <p className="note"><b>{selected.size} selected</b> · {list.length} available. One label per asset. Reprinting never makes a new code.</p>
      <ErrorBanner error={error ?? action.error} />
      {list.map((a) => (
        <Row key={a.id} icon={selected.has(a.id) ? "qr" : kind === "vehicle" ? "truck" : "machine"} selected={selected.has(a.id)} onClick={() => flip(a.id)}
          title={<>{selected.has(a.id) ? "Selected · " : ""}{a.plate} <Ownership value={a.ownership} /></>}
          sub={`${a.asset_type} · ${a.code} · ${a.label_printed_at ? `printed ${when(a.label_printed_at)}` : "never printed"}`}
          right={a.label_printed_at ? <Badge kind="ok">Printed</Badge> : <Badge kind="pending">New</Badge>} />
      ))}
      <div className="actions">
        <button className="btn primary" disabled={!selected.size || action.busy} onClick={() => print(false)}>Print selected ({selected.size})</button>
        {unprinted > 0 && <button className="btn" disabled={action.busy} onClick={() => print(true)}>Print all {unprinted} without a label</button>}
        {selected.size > 0 && <button className="btn" onClick={() => setSelected(new Set())}>Cancel selection</button>}
      </div>
      <p className="note">Labels are 6 × 6 cm, 12 per A4 sheet. The QR holds only the asset code, so a damaged label is reprinted with the same code.</p>
    </Screen>
  );
}
