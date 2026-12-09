import { useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { get, post, type Alert } from "../api";
import { when } from "../format";
import { isAdmin } from "../App";
import { Badge, Empty, ErrorBanner, Field, KV, Row, Screen, Segments, toast, useAction, useLoad } from "../ui";

interface AlertList { rules: Record<string, string>; items: Alert[] }

const ICON: Record<string, string> = {
  count_gap: "scale", negative_stock: "scale", short_delivery: "in", receipt_below_authorised: "receipt",
  duplicate_receipt: "receipt", plate_mismatch: "receipt", bc_missing_slip: "erp", slip_unposted: "erp", bc_mismatch: "erp",
  typed_instead_of_scanned: "qr", many_corrections: "user", correction_requested: "receipt", two_places: "pin",
};

export function alertLink(a: Alert): string {
  if (a.count_id) return `/counts/${a.count_id}`;
  if (a.correction_id) return `/corrections/${a.correction_id}`;
  if (a.barrel_id) return `/setup/barrels/${a.barrel_id}`;
  return `/alerts/${a.id}`;
}

export default function Alerts() {
  const [status, setStatus] = useState<"open" | "resolved">("open");
  const { data, error, loading } = useLoad<AlertList>(`/admin/alerts?status=${status}`, 60_000);
  const items = data?.items ?? [];
  const corrections = items.filter((a) => a.rule === "correction_requested" && a.status === "open");
  const others = items.filter((a) => !corrections.includes(a));
  return (
    <Screen title="Alerts" icon="bell">
      <Segments value={status} onChange={setStatus} options={[["open", "Needs review"], ["resolved", "Done"]]} />
      <ErrorBanner error={error} />
      {!loading && items.length === 0 && <Empty>{status === "open" ? "Nothing needs review. Good." : "No resolved alerts yet."}</Empty>}
      {others.map((a) => (
        <Row key={a.id} icon={ICON[a.rule] ?? "warn"} to={alertLink(a)} title={a.title}
          sub={`${data?.rules[a.rule] ?? a.rule} · ${when(a.created_at)}`}
          right={a.status === "open" ? <Badge kind={a.severity}>{a.severity === "high" ? "Check now" : "Review"}</Badge> : <Badge kind="ok">Done</Badge>} />
      ))}
      {corrections.map((a) => (
        <div key={a.id} className="card" style={{ background: "var(--warn-bg)", borderColor: "#f1dfc0" }}>
          <b>{a.title}</b>
          <p className="note" style={{ color: "var(--warn-ink)" }}>{a.detail}</p>
          <Link className="btn" to={alertLink(a)}>Review correction</Link>
        </div>
      ))}
    </Screen>
  );
}

const QUICK = ["Checked with storekeeper, correct", "Entry error, correction requested", "Reported to supervisor"];

export function AlertReview() {
  const { id } = useParams();
  const nav = useNavigate();
  const { data, error } = useLoad<AlertList>("/admin/alerts?status=all&limit=500");
  const [note, setNote] = useState("");
  const action = useAction();
  const a = data?.items.find((x) => x.id === id);
  if (!a) return <Screen title="Alert" back><ErrorBanner error={error} />{data && <Empty>This alert was not found.</Empty>}</Screen>;

  const resolve = () => action.run(async () => {
    await post(`/admin/alerts/${a.id}/resolve`, { note });
    toast("Alert closed");
    nav("/alerts");
  });
  const openBc = async () => nav(`/erp/entries/${a.bc_entry_no}`);

  return (
    <Screen title={data?.rules[a.rule] ?? "Alert"} back>
      <div className="card"><b style={{ fontSize: 17 }}>{a.title}</b><p className="note" style={{ marginTop: 6 }}>{a.detail}</p></div>
      <KV rows={[["Severity", <Badge key="s" kind={a.severity}>{a.severity}</Badge>], ["Raised", when(a.created_at)],
        ["Status", a.status === "open" ? "Needs review" : `Closed ${when(a.resolved_at)}`], ["Outcome", a.resolution]]} />
      {a.movement_id && <Link className="btn" to={`/movements/${a.movement_id}`}>Open the slip</Link>}
      {a.asset_id && <Link className="btn" to={`/assets/${a.asset_id}`}>Vehicle or machine history</Link>}
      {a.bc_entry_no && a.status === "open" && <button className="btn" onClick={openBc}>Link this BC entry to a slip</button>}
      {a.status === "open" && (isAdmin() ? (
        <>
          <ErrorBanner error={action.error} />
          <Field label="What did you find? (required)">
            <textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} />
          </Field>
          <div className="seg">{QUICK.map((q) => <button key={q} type="button" onClick={() => setNote(q)}>{q}</button>)}</div>
          <div className="actions"><button className="btn primary" disabled={note.trim().length < 2 || action.busy} onClick={resolve}>Close alert</button></div>
        </>
      ) : <p className="note">An admin closes alerts.</p>)}
    </Screen>
  );
}

export async function openAlertsCount(): Promise<number> {
  const d = await get<AlertList>("/admin/alerts?status=open");
  return d.items.length;
}
