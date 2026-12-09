import { useState } from "react";
import { useNavigate, useParams, useSearchParams } from "react-router-dom";
import { download, post, type StoreWithDevices } from "../api";
import { when } from "../format";
import { isAdmin } from "../App";
import { Badge, Empty, ErrorBanner, Field, KV, Row, Screen, toast, useAction, useLoad } from "../ui";

export interface Barrel { id: string; code: string; store_id: string; store_code: string | null; status: string; site_code: string | null; note: string; active: boolean; label_printed_at: number | null; updated_at: number | null; loss_pending?: boolean }
interface BarrelEvent { id: string; from_status: string; to_status: string; site_code: string | null; note: string; state: "applied" | "pending" | "approved" | "rejected"; recorded_by_name: string | null; occurred_at: number; decided_at: number | null; decision_note: string }

export const BARREL_STATUS: Record<string, string> = {
  at_station: "At the station", in_transit: "On the way", at_site: "At a site", in_use: "In use", empty: "Empty", lost: "Lost", disposed: "Disposed",
};

/** Reusable barrels of one store (or all), each with its own QR label. Status is packaging only, never fuel stock. */
export default function Barrels() {
  const [params] = useSearchParams();
  const storeId = params.get("store") ?? "";
  const { data, error, reload } = useLoad<Barrel[]>(`/admin/barrels${storeId ? `?store_id=${storeId}` : ""}`);
  const stores = useLoad<StoreWithDevices[]>("/admin/stores");
  const [count, setCount] = useState("10");
  const [store, setStore] = useState(storeId);
  const action = useAction();
  const nav = useNavigate();
  const admin = isAdmin();
  const unprinted = (data ?? []).filter((b) => !b.label_printed_at && b.active);
  const register = () => action.run(async () => {
    const made = await post<Barrel[]>("/admin/barrels", { store_id: store, count: Number(count) });
    toast(`${made.length} barrel(s) registered. Print their labels next.`);
    await reload();
  });
  const print = (list: Barrel[]) => action.run(async () => {
    await download("POST", "/admin/barrels/labels.pdf", "barrel-labels.pdf", { barrel_ids: list.map((b) => b.id) });
    await reload();
  });
  return (
    <Screen title="Barrel register" back="/setup">
      <ErrorBanner error={error ?? action.error} />
      <p className="note">For stores set to "QR tracked" barrels. Each barrel's QR names the barrel, not the fuel in it. A lost barrel needs your approval and never changes fuel stock.</p>
      {data && data.length === 0 && <Empty>No barrels yet.</Empty>}
      {data?.map((b) => (
        <Row key={b.id} icon="qr" to={`/setup/barrels/${b.id}`} title={`${b.code} · ${BARREL_STATUS[b.status] ?? b.status}`}
          sub={`${b.store_code}${b.site_code ? ` · site ${b.site_code}` : ""} · ${b.label_printed_at ? "label printed" : "no label yet"}`}
          right={b.loss_pending ? <Badge kind="high">Loss to review</Badge> : undefined} />
      ))}
      {unprinted.length > 0 && <div className="actions"><button className="btn" disabled={action.busy} onClick={() => print(unprinted)}>Print {unprinted.length} new label(s)</button></div>}
      {admin && (
        <div className="card">
          <b>Register barrels</b>
          <div className="inline">
            <Field label="Store">
              <select value={store} onChange={(e) => setStore(e.target.value)}>
                <option value="">Choose…</option>
                {stores.data?.filter((s) => s.active).map((s) => <option key={s.id} value={s.id}>{s.code} · {s.name}</option>)}
              </select>
            </Field>
            <Field label="How many"><input inputMode="numeric" value={count} onChange={(e) => setCount(e.target.value.replace(/\D/g, "").slice(0, 3))} /></Field>
          </div>
          <div className="actions"><button className="btn primary" disabled={!store || !Number(count) || action.busy} onClick={register}>Register barrels</button></div>
          {store && <button className="link" onClick={() => nav(`/setup/barrels?store=${store}`)}>Show only this store's barrels</button>}
        </div>
      )}
    </Screen>
  );
}

export function BarrelDetail() {
  const { id } = useParams();
  const { data, error, reload } = useLoad<{ barrel: Barrel; events: BarrelEvent[] }>(`/admin/barrels/${id}`);
  const [note, setNote] = useState("");
  const [status, setStatus] = useState("");
  const action = useAction();
  if (!data) return <Screen title="Barrel" back><ErrorBanner error={error} /></Screen>;
  const b = data.barrel;
  const pending = data.events.find((e) => e.state === "pending");
  const admin = isAdmin();
  const decide = (verb: "approve" | "reject") => action.run(async () => {
    await post(`/admin/barrel-events/${pending!.id}/${verb}`, { note });
    setNote(""); await reload();
  });
  const setTo = () => action.run(async () => { await post(`/admin/barrels/${b.id}/status`, { status, note }); setNote(""); setStatus(""); await reload(); });
  return (
    <Screen title={b.code} back>
      <KV rows={[["Status", BARREL_STATUS[b.status] ?? b.status], ["Site", b.site_code], ["Store", b.store_code], ["Label", b.label_printed_at ? `printed ${when(b.label_printed_at)}` : "not printed"]]} />
      <ErrorBanner error={action.error} />
      {pending && (
        <div className="card">
          <b>Reported lost by {pending.recorded_by_name ?? "the storekeeper"}</b>
          <p className="note">{when(pending.occurred_at)} · {pending.note}. Approving marks the barrel lost. Fuel stock does not change: a fuel loss goes through a stock count or correction.</p>
          {admin && <>
            <Field label="Your reason"><input value={note} onChange={(e) => setNote(e.target.value)} /></Field>
            <div className="actions">
              <button className="btn primary" disabled={note.trim().length < 2 || action.busy} onClick={() => decide("approve")}>Approve barrel loss</button>
              <button className="btn" disabled={note.trim().length < 2 || action.busy} onClick={() => decide("reject")}>Reject</button>
            </div>
          </>}
        </div>
      )}
      <p className="section">History</p>
      {data.events.length === 0 && <p className="note">No changes yet.</p>}
      {data.events.map((e) => (
        <Row key={e.id} icon="sync" title={`${BARREL_STATUS[e.from_status] ?? e.from_status} → ${BARREL_STATUS[e.to_status] ?? e.to_status}${e.site_code ? ` (${e.site_code})` : ""}`}
          sub={`${when(e.occurred_at)} · ${e.recorded_by_name ?? ""}${e.note ? ` · ${e.note}` : ""}${e.state === "pending" ? " · waiting for approval" : e.state === "rejected" ? ` · rejected: ${e.decision_note}` : ""}`} />
      ))}
      {admin && !pending && (
        <div className="card">
          <b>Change status</b>
          <Field label="New status">
            <select value={status} onChange={(e) => setStatus(e.target.value)}>
              <option value="">Choose…</option>
              {Object.entries(BARREL_STATUS).filter(([k]) => k !== b.status).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
            </select>
          </Field>
          <Field label="Reason"><input value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. damaged, disposed of" /></Field>
          <div className="actions"><button className="btn" disabled={!status || note.trim().length < 2 || action.busy} onClick={setTo}>Save status</button></div>
        </div>
      )}
    </Screen>
  );
}
