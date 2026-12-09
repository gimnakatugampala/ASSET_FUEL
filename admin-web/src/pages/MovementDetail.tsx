import { useEffect, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { photoUrl, post, signatureUrl, type Alert, type Asset, type BcEntry, type Correction, type Movement, type SignatureRole } from "../api";
import { KIND_LABEL, litres, rupees, signed, target, when } from "../format";
import { isAdmin } from "../App";
import { Badge, ErrorBanner, Field, KV, Screen, toast, useAction, useLoad } from "../ui";
import { ErpBadge } from "./rows";

interface Detail { movement: Movement; asset: Asset | null; corrections: Correction[]; adjustments: Movement[]; alerts: Alert[]; bc_entries: BcEntry[]; ocr_text?: string; purchase?: Movement | null; delivery?: Movement | null; bought_at_store?: string | null }

export default function MovementDetail() {
  const { id } = useParams();
  const { data, error } = useLoad<Detail>(`/admin/movements/${id}`);
  const [photo, setPhoto] = useState<string | null>(null);

  useEffect(() => {
    if (!data?.movement.has_photo) return;
    let url = "";
    photoUrl(data.movement.id).then((u) => { url = u; setPhoto(u); }).catch(() => setPhoto(null));
    return () => { if (url) URL.revokeObjectURL(url); };
  }, [data?.movement.id, data?.movement.has_photo]);

  if (!data) return <Screen title="Entry" back><ErrorBanner error={error} /></Screen>;
  const m = data.movement;
  const corrected = data.adjustments.reduce((s, a) => s + (a.asset_delta_ml || -a.store_delta_ml || 0), 0);
  const scan = { qr: "QR scanned", digits: "Typed plate digits", list: "Picked from list" }[m.scan_method] ?? "";

  return (
    <Screen title="Movement" back>
      <KV rows={[
        ["Slip", m.slip_no],
        ["Type", KIND_LABEL[m.kind]],
        [m.kind === "receipt" ? "Store" : "To", m.kind === "transfer" ? m.dest_store_code : m.kind === "receipt" || m.kind === "adjustment" || m.kind === "opening" || m.kind === "purchase" ? m.store_code : (
          m.asset_id ? <Link to={`/assets/${m.asset_id}`}>{target(m)}{m.asset_kind ? ` · ${m.asset_kind === "machine" ? "Machine" : "Vehicle"}` : ""}</Link> : target(m))],
        ["Litres", litres(m.litres_ml)],
        ["Corrected by admin", corrected ? signed(m.kind === "receipt" ? -corrected : corrected) : null],
        ["Source", m.kind === "outside" || m.kind === "purchase" ? m.station_name : m.kind === "issue" || m.kind === "transfer" ? m.store_code : null],
        ["Bought by store", data.bought_at_store ?? null],
        ["Amount paid", rupees(m.amount_cents) || null],
        ["Receipt date", m.receipt_date || null],
        ["Plate on receipt", m.receipt_plate || null],
        ["Ordered / delivery note", m.expected_ml != null ? litres(m.expected_ml) : null],
        ["Authorised on slip", m.authorised_ml != null ? litres(m.authorised_ml) : null],
        [m.kind === "outside" || m.kind === "purchase" ? "Receipt no." : "Reference", m.reference],
        ["Reading", m.reading],
        ["How chosen", scan],
        ["Storekeeper", m.recorded_by_name],
        ["Time", when(m.occurred_at)],
        ["Reached server", when(m.received_at)],
        ["Note", m.note],
        ["ERP", <span key="erp"><ErpBadge m={m} />{m.erp_document_no ? ` ${m.erp_document_no}` : ""}</span>],
      ]} />
      {(m.kind === "purchase" || m.kind === "transfer") && (data.delivery ? (
        <Link className={`banner ${data.delivery.litres_ml < m.litres_ml ? "warn" : "info"}`} to={`/movements/${data.delivery.id}`}>
          Received {litres(data.delivery.litres_ml)} on {data.delivery.slip_no}{data.delivery.litres_ml < m.litres_ml ? ` · ${litres(m.litres_ml - data.delivery.litres_ml)} lost in transit` : ""}
        </Link>
      ) : <div className="banner warn">{m.kind === "transfer" ? `On the way to ${m.dest_store_code ?? "the store"}: not received yet. It is out of ${m.store_code}'s stock and not yet in the other store's.` : "In transit: not received yet. Stock is unchanged until the store records it."}</div>)}
      {data.purchase && (
        <Link className="banner info" to={`/movements/${data.purchase.id}`}>
          {data.purchase.kind === "transfer"
            ? `Delivery of transfer ${data.purchase.slip_no}: sent ${litres(data.purchase.litres_ml)} from ${data.purchase.store_code}`
            : `Delivery of purchase ${data.purchase.slip_no}: bought ${litres(data.purchase.litres_ml)} at ${data.purchase.station_name}, receipt ${data.purchase.reference}`}
        </Link>
      )}
      {m.no_photo_reason && <div className="banner warn">Typed in, no photo. Reason: {m.no_photo_reason}</div>}
      <ReadVsSaved m={m} text={data.ocr_text ?? ""} />
      {(m.duplicate_receipt || m.plate_mismatch) && (
        <div className="banner warn">{m.duplicate_receipt ? "This receipt number was already used at this station. " : ""}{m.plate_mismatch ? "The plate on the receipt did not match." : ""}</div>
      )}
      {m.erp_status === "pending" && ["issue", "receipt", "outside", "adjustment"].includes(m.kind) && (
        <Link className="btn primary" to={`/movements/${m.id}/link`}>Link ERP document</Link>
      )}
      {["issue", "receipt", "outside", "purchase", "transfer"].includes(m.kind) && <Signatures m={m} />}
      {m.has_photo ? (
        <div className="card"><b>Receipt photo</b>{photo ? <img className="photo" src={photo} alt="Receipt" style={{ marginTop: 8 }} /> : <p className="note">Loading photo…</p>}</div>
      ) : (m.kind === "receipt" || m.kind === "outside" || m.kind === "purchase") ? (
        <div className="card"><b>No photo</b><p className="note">The photo has not reached the server yet, or none was taken.</p></div>
      ) : (
        <div className="card"><b>Receipt evidence · not applicable</b><p className="note">This is an internal store entry. Outside fills and deliveries show their photo here.</p></div>
      )}
      {data.corrections.map((c) => (
        <Link key={c.id} to={`/corrections/${c.id}`} className="banner warn">
          Correction {c.status}: {litres(c.original_ml)} → {litres(c.proposed_ml)} · {c.reason}
        </Link>
      ))}
      {data.alerts.map((a) => (
        <Link key={a.id} to={`/alerts/${a.id}`} className={`banner ${a.status === "open" ? "warn" : "info"}`}>
          <Badge kind={a.status === "open" ? a.severity : "ok"}>{a.status === "open" ? a.severity : "resolved"}</Badge>{a.title}
        </Link>
      ))}
      {data.bc_entries.map((e) => (
        <p key={e.entry_no} className="note">BC entry {e.entry_no}: {e.document_no} · {litres(Math.abs(e.quantity_ml))} at {e.location_code} on {e.posting_date} ({e.match})</p>
      ))}
      {data.adjustments.map((a) => (
        <p key={a.id} className="note">{a.slip_no}: {a.note}</p>
      ))}
      {isAdmin() || <p className="note">Office accounts can link ERP documents. Approvals need an admin.</p>}
    </Screen>
  );
}

/** What the tablet camera read from the receipt, next to what was saved. A difference was typed by hand. */
function ReadVsSaved({ m, text }: { m: Movement; text: string }) {
  const [open, setOpen] = useState(false);
  if (m.read_litres_ml == null && !m.read_reference && m.read_amount_cents == null && !text) return null;
  const rows: [string, string, string][] = [
    ["Litres", m.read_litres_ml != null ? litres(m.read_litres_ml) : "–", litres(m.litres_ml)],
    ["Receipt no.", m.read_reference || "–", m.reference || "–"],
    ["Amount", m.read_amount_cents != null ? rupees(m.read_amount_cents) : "–", rupees(m.amount_cents) || "–"],
  ];
  return (
    <div className="card">
      <b>Read from the receipt</b>
      <table className="readsaved">
        <thead><tr><th></th><th>Camera read</th><th>Saved</th></tr></thead>
        <tbody>
          {rows.map(([label, read, saved]) => (
            <tr key={label} className={read !== "–" && read !== saved ? "changed" : ""}><td>{label}</td><td>{read}</td><td>{saved}</td></tr>
          ))}
        </tbody>
      </table>
      {text && <button className="link" onClick={() => setOpen(!open)}>{open ? "Hide" : "Show"} the text the camera read</button>}
      {open && <pre className="ocr">{text}</pre>}
    </div>
  );
}

/** The three sign-off boxes of the paper Goods Issued Note, as signed on the tablet. */
function Signatures({ m }: { m: Movement }) {
  const [urls, setUrls] = useState<Partial<Record<SignatureRole, string>>>({});
  const roles = (m.signatures ?? []).join(",");
  useEffect(() => {
    const made: string[] = [];
    let live = true;
    for (const role of m.signatures ?? []) {
      signatureUrl(m.id, role).then((u) => { made.push(u); if (live) setUrls((old) => ({ ...old, [role]: u })); }).catch(() => undefined);
    }
    return () => { live = false; made.forEach((u) => URL.revokeObjectURL(u)); };
  }, [m.id, roles]); // eslint-disable-line react-hooks/exhaustive-deps
  const other = m.kind === "purchase" || m.kind === "transfer" || m.purchase_id ? "Carried by" : m.kind === "receipt" ? "Delivered by" : m.dest_type === "site" ? "Collected by" : "Requested by (driver)";
  const boxes: [SignatureRole, string, string, string][] = [
    ["requested", other, m.requested_by_name, m.requested_by_title],
    ["issued", m.kind === "receipt" ? "Received by" : m.kind === "purchase" ? "Bought by" : m.kind === "transfer" ? "Sent by" : "Issued by", m.recorded_by_name ?? "", "Storekeeper"],
    ["certified", "Certified by", m.certified_by_name, m.certified_by_title],
  ];
  const shown = boxes.filter(([role, , name]) => role !== "certified" || name || m.signatures?.includes(role));
  return (
    <div className="card">
      <b>Signatures</b>
      {!m.signatures?.length && <p className="note">This slip was saved without signatures.</p>}
      <div className="signatures">
        {shown.map(([role, label, name, title]) => (
          <div key={role} className="signature">
            <span className="note">{label}</span>
            {urls[role] ? <img src={urls[role]} alt={`${label} signature`} /> : <div className="unsigned">{m.signatures?.includes(role) ? "Loading…" : "Not signed"}</div>}
            <span>{name || "–"}{title ? ` · ${title}` : ""}</span>
          </div>
        ))}
      </div>
    </div>
  );
}

export function LinkErp() {
  const { id } = useParams();
  const nav = useNavigate();
  const { data, error } = useLoad<Detail>(`/admin/movements/${id}`);
  const [doc, setDoc] = useState("");
  const action = useAction();
  if (!data) return <Screen title="Link ERP document" back><ErrorBanner error={error} /></Screen>;
  const m = data.movement;
  const save = (notNeeded: boolean) => action.run(async () => {
    await post(`/admin/movements/${m.id}/erp`, notNeeded ? { not_needed: true, note: "Not needed in BC" } : { document_no: doc });
    toast(notNeeded ? "Marked as not needed in BC" : `Linked to ${doc}`);
    nav(-1);
  });
  return (
    <Screen title="Link ERP document" back>
      <KV rows={[["Record", m.slip_no], ["Litres", litres(m.litres_ml)], ["Asset", target(m)]]} />
      <ErrorBanner error={action.error} />
      <Field label="Business Central document no." hint="Posting in Business Central stays with the office. This only links the number.">
        <input value={doc} onChange={(e) => setDoc(e.target.value.toUpperCase())} placeholder="GIN/000451" autoFocus />
      </Field>
      <div className="spacer" />
      <div className="actions">
        <button className="btn primary" disabled={!doc.trim() || action.busy} onClick={() => save(false)}>Link and mark posted</button>
        {m.kind === "outside" && <button className="btn" disabled={action.busy} onClick={() => save(true)}>Not needed in BC</button>}
        <button className="btn" onClick={() => nav(-1)}>Cancel</button>
      </div>
    </Screen>
  );
}
