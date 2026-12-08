import { useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { post, type Correction } from "../api";
import { litres, signed, target, when } from "../format";
import { isAdmin } from "../App";
import { ErrorBanner, Field, KV, Screen, Stat, toast, useAction, useLoad } from "../ui";

export default function CorrectionReview() {
  const { id } = useParams();
  const nav = useNavigate();
  const { data, error } = useLoad<Correction>(`/admin/corrections/${id}`);
  const [reason, setReason] = useState("");
  const action = useAction();
  if (!data) return <Screen title="Correction" back><ErrorBanner error={error} /></Screen>;
  const m = data.movement;
  const now = data.effective_ml ?? m.litres_ml;
  const decide = (what: "approve" | "reject") => action.run(async () => {
    await post(`/admin/corrections/${data.id}/${what}`, { reason });
    toast(what === "approve" ? "Correction approved" : "Correction rejected");
    nav("/alerts");
  });
  return (
    <Screen title={m.kind === "outside" ? "Receipt difference" : "Correction request"} back>
      <div className="stats">
        <Stat label={m.kind === "outside" ? "On slip" : "Saved"} value={litres(now)} />
        <Stat label="Asked" value={litres(data.proposed_ml)} />
      </div>
      <KV rows={[
        ["Slip", <Link key="s" to={`/movements/${m.id}`}>{m.slip_no}</Link>],
        ["Asset", target(m)],
        ["Station", m.station_name],
        ["Receipt no.", m.kind === "outside" ? m.reference : null],
        ["Change", signed(data.proposed_ml - now)],
        ["Reason given", data.reason],
        ["Asked by", data.requested_by_name ?? "–"],
        ["Asked", when(data.requested_at)],
        ["Status", data.status],
        ["Decision", data.decision_note],
      ]} />
      <p className="note">{m.kind === "outside" ? "Only the receipt quantity counts toward the asset." : "The saved slip is never changed. Approving adds an adjustment linked to it."}</p>
      {data.status === "open" && isAdmin() && (
        <>
          <ErrorBanner error={action.error} />
          <Field label="Your note (required)"><input value={reason} onChange={(e) => setReason(e.target.value)} placeholder="e.g. checked pump meter" /></Field>
          <div className="spacer" />
          <div className="actions">
            <button className="btn primary" disabled={reason.trim().length < 2 || action.busy} onClick={() => decide("approve")}>Approve {litres(data.proposed_ml)}</button>
            <button className="btn" disabled={reason.trim().length < 2 || action.busy} onClick={() => decide("reject")}>Keep {litres(now)} (reject)</button>
          </div>
        </>
      )}
    </Screen>
  );
}
