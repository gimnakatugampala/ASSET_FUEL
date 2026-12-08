import type { Movement } from "../api";
import { KIND_LABEL, litres, target, when } from "../format";
import { Badge, Ownership, Row } from "../ui";

export function movementIcon(m: Movement): string {
  if (m.kind === "receipt") return "in";
  if (m.kind === "outside") return "receipt";
  if (m.kind === "adjustment" || m.kind === "opening") return "scale";
  if (m.dest_type === "site") return "site";
  return m.asset_kind === "machine" ? "machine" : "truck";
}

export function MovementRow({ m, erp }: { m: Movement; erp?: boolean }) {
  const what = m.kind === "issue"
    ? `${m.asset_kind === "machine" ? "Machine" : m.dest_type === "site" ? "Site" : "Vehicle"} · ${litres(m.litres_ml)} · ${m.store_code ?? ""}`
    : m.kind === "outside"
      ? `${litres(m.litres_ml)} · ${m.station_name ?? "Outside station"}`
      : `${KIND_LABEL[m.kind]} · ${litres(m.litres_ml)} · ${m.store_code ?? ""}`;
  const title = m.kind === "issue" || m.kind === "outside" ? target(m) : erp ? m.slip_no : KIND_LABEL[m.kind];
  return (
    <Row
      icon={movementIcon(m)}
      to={`/movements/${m.id}`}
      title={erp ? m.slip_no : title}
      sub={erp ? `${litres(m.litres_ml)} · ${target(m)} · ${when(m.occurred_at)}` : `${what} · ${when(m.occurred_at)}`}
      right={erp ? <ErpBadge m={m} /> : m.asset_ownership ? <Ownership value={m.asset_ownership} /> : undefined}
    />
  );
}

export function ErpBadge({ m }: { m: Movement }) {
  if (m.erp_status === "posted") return <Badge kind="posted">{m.erp_linked_by === "probable" ? "Posted?" : "Posted"}</Badge>;
  if (m.erp_status === "not_needed") return <Badge kind="not_needed">Not needed</Badge>;
  return <Badge kind="pending">Awaiting</Badge>;
}
