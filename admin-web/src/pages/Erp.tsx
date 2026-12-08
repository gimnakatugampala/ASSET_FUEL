import { useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import { download, post, type BcEntry, type ErpStatus, type Movement } from "../api";
import { ago, isoDay, litres, target, when } from "../format";
import { isAdmin } from "../App";
import { Badge, Empty, ErrorBanner, KV, Row, Screen, Segments, toast, useAction, useLoad } from "../ui";
import { MovementRow } from "./rows";

interface ErpData { status: ErpStatus; waiting: Movement[]; posted: Movement[]; missing_in_app: BcEntry[] }

export default function Erp() {
  const [tab, setTab] = useState<"waiting" | "posted" | "missing">("waiting");
  const { data, error, reload } = useLoad<ErpData>("/admin/erp", 60_000);
  const action = useAction();
  const s = data?.status;

  const sync = () => action.run(async () => {
    const r = await post<{ ok: boolean; error?: string; entries_added?: number }>("/admin/erp/sync");
    toast(r.ok ? `Read ${r.entries_added ?? 0} new BC entries` : `BC: ${r.error}`);
    await reload();
  });
  const exportXlsx = () => action.run(() => download("GET", `/admin/reports/movements.xlsx?start=${isoDay(-31)}&end=${isoDay()}`, `asset-fuel-${isoDay()}.xlsx`));

  return (
    <Screen title="ERP queue" icon="erp">
      <ErrorBanner error={error ?? action.error} />
      {s && (
        <div className="card">
          {s.enabled ? (
            <>
              <b>Business Central {s.last_error ? "needs attention" : "connected (read only)"}</b>
              <p className="note">{s.last_error ? s.last_error : `Last read ${ago(s.last_ok_at)}.`} {s.go_live ? `Checks from ${s.go_live}.` : ""}</p>
            </>
          ) : (
            <>
              <b>Business Central link is off</b>
              <p className="note">Slips still wait here until the office links the BC document number by hand. See server/README.md to switch on the automatic check.</p>
            </>
          )}
          {s.enabled && isAdmin() && <button className="btn small" disabled={action.busy} onClick={sync} style={{ marginTop: 8 }}>{action.busy ? "Reading BC…" : "Read BC now"}</button>}
        </div>
      )}
      <Segments value={tab} onChange={setTab} options={[["waiting", `Awaiting ${s ? s.waiting : ""}`], ["posted", "Posted"], ["missing", `In BC, not in app ${s ? s.missing_in_app : ""}`]]} />
      {data && tab === "waiting" && (data.waiting.length ? data.waiting.map((m) => <MovementRow key={m.id} m={m} erp />) : <Empty>Every slip is posted.</Empty>)}
      {data && tab === "posted" && (data.posted.length ? data.posted.map((m) => <MovementRow key={m.id} m={m} erp />) : <Empty>Nothing posted yet.</Empty>)}
      {data && tab === "missing" && (data.missing_in_app.length ? data.missing_in_app.map((e) => (
        <Row key={e.entry_no} icon="erp" to={`/erp/entries/${e.entry_no}`} title={e.document_no}
          sub={`${litres(Math.abs(e.quantity_ml))} · ${e.location_code} · ${e.posting_date}`} right={<Badge kind="high">No slip</Badge>} />
      )) : <Empty>Every BC diesel entry has a slip.</Empty>)}
      <div className="spacer" />
      <button className="btn" disabled={action.busy} onClick={exportXlsx}>Export Excel (last 31 days)</button>
      <p className="note">Posting changes status only. Stock is never counted twice.</p>
    </Screen>
  );
}

export function LinkBcEntry() {
  const { no } = useParams();
  const nav = useNavigate();
  const { data, error } = useLoad<ErpData>("/admin/erp");
  const action = useAction();
  const [chosen, setChosen] = useState<string | null>(null);
  const entry = data?.missing_in_app.find((e) => String(e.entry_no) === no);
  if (!data) return <Screen title="BC entry" back><ErrorBanner error={error} /></Screen>;
  if (!entry) return <Screen title="BC entry" back><Empty>This BC entry is already linked.</Empty></Screen>;
  const want = entry.quantity_ml < 0 ? "issue" : "receipt";
  const candidates = data.waiting.filter((m) => m.kind === want)
    .sort((a, b) => Math.abs(a.litres_ml - Math.abs(entry.quantity_ml)) - Math.abs(b.litres_ml - Math.abs(entry.quantity_ml)));
  const link = () => action.run(async () => {
    await post(`/admin/erp/entries/${entry.entry_no}/link`, { movement_id: chosen });
    toast("Linked");
    nav("/erp");
  });
  return (
    <Screen title="Link BC entry" back>
      <KV rows={[["BC document", entry.document_no], ["External doc. no.", entry.external_document_no || "(empty)"], ["Litres", litres(Math.abs(entry.quantity_ml))],
        ["Location", entry.location_code], ["Posting date", entry.posting_date], ["Type", entry.entry_type]]} />
      <p className="note">Pick the tablet slip this BC entry belongs to. Closest litres first. If there is none, fuel may have been issued without the tablet: keep the alert open and ask the store.</p>
      <ErrorBanner error={action.error} />
      {candidates.length === 0 && <Empty>No waiting {want === "issue" ? "issues" : "receipts"}.</Empty>}
      {candidates.slice(0, 30).map((m) => (
        <Row key={m.id} icon="erp" selected={chosen === m.id} onClick={() => setChosen(m.id)} title={m.slip_no}
          sub={`${litres(m.litres_ml)} · ${target(m)} · ${m.store_code} · ${when(m.occurred_at)}`} right={<span />} />
      ))}
      <div className="actions"><button className="btn primary" disabled={!chosen || action.busy} onClick={link}>Link and mark posted</button></div>
    </Screen>
  );
}
