import { Badge, Empty, ErrorBanner, Row, Screen, useLoad } from "../ui";

interface HealthItem { kind: string; severity: "high" | "medium" | "low"; title: string; detail: string; store_id?: string; asset_id?: string; user_id?: string; device_id?: string }

/** Gaps in the register and in counting, so they are fixed before they turn into alerts. */
export default function Health() {
  const { data, error } = useLoad<{ items: HealthItem[] }>("/admin/health", 60_000);
  const link = (i: HealthItem) =>
    i.store_id ? `/setup/stores/${i.store_id}` : i.user_id ? `/setup/people/${i.user_id}` : i.kind === "no_label" ? "/setup/labels" : undefined;
  return (
    <Screen title="Register health" back="/setup">
      <ErrorBanner error={error} />
      {data && data.items.length === 0 && <Empty>All good: every store counted on time, every vehicle labelled, every tablet in touch.</Empty>}
      {data?.items.map((i, n) => (
        <Row key={n} icon="warn" to={link(i)} title={i.title} sub={i.detail}
          right={<Badge kind={i.severity}>{i.severity === "high" ? "Fix now" : i.severity === "medium" ? "Soon" : "Tidy up"}</Badge>} />
      ))}
    </Screen>
  );
}
