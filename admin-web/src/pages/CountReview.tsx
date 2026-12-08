import { useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import { post, type Count } from "../api";
import { litres, signed, when } from "../format";
import { isAdmin } from "../App";
import { ErrorBanner, Field, KV, Screen, Stat, toast, useAction, useLoad } from "../ui";

export default function CountReview() {
  const { id } = useParams();
  const nav = useNavigate();
  const { data, error } = useLoad<Count>(`/admin/counts/${id}`);
  const [reason, setReason] = useState("");
  const action = useAction();
  if (!data) return <Screen title="Stock correction" back><ErrorBanner error={error} /></Screen>;
  const change = data.counted_ml - data.server_stock_ml;
  const open = data.status === "open" || data.status === "recount";
  const decide = (what: "approve" | "recount") => action.run(async () => {
    await post(`/admin/counts/${data.id}/${what}`, { reason });
    toast(what === "approve" ? "Count approved. Stock adjusted." : "Recount asked");
    nav("/alerts");
  });
  return (
    <Screen title="Stock correction" back>
      <div className="stats">
        <Stat label="Recorded" value={litres(data.server_stock_ml)} />
        <Stat label="Measured" value={litres(data.counted_ml)} />
      </div>
      <KV rows={[
        ["Difference", signed(change)],
        ["Store", `${data.store_code} ${data.store_name ? `· ${data.store_name}` : ""}`],
        ["Counted by", data.counted_by_name ?? "–"],
        ["When", when(data.occurred_at)],
        ["Tablet showed", litres(data.expected_ml)],
        ["Note", data.note],
        ["Status", data.status],
        ["Decision", data.decision_reason],
      ]} />
      <p className="note">The original balance stays in history. Approving adds one adjustment so the store matches the count at the time it was taken.</p>
      {data.expected_ml !== data.server_stock_ml && <p className="note">The tablet had {litres(data.expected_ml)} when counting; the server had {litres(data.server_stock_ml)} (entries from other tablets or late uploads).</p>}
      {open && isAdmin() && (
        <>
          <ErrorBanner error={action.error} />
          <Field label="Reason (required)"><input value={reason} onChange={(e) => setReason(e.target.value)} placeholder="e.g. dipstick checked twice, small leak found" /></Field>
          <div className="spacer" />
          <div className="actions">
            <button className="btn primary" disabled={reason.trim().length < 2 || action.busy} onClick={() => decide("approve")}>
              {reason.trim().length < 2 ? "Enter reason to approve" : `Approve ${signed(change)}`}
            </button>
            <button className="btn" disabled={reason.trim().length < 2 || action.busy} onClick={() => decide("recount")}>Reject and ask for recount</button>
          </div>
        </>
      )}
    </Screen>
  );
}
